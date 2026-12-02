package com.mailhub.app.ui.contacts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mailhub.app.AppGraph
import com.mailhub.app.data.entity.ContactCandidate
import com.mailhub.app.ui.TimeFmt
import com.mailhub.app.ui.components.AccountAvatar
import com.mailhub.app.ui.components.EmptyState
import com.mailhub.app.ui.components.GroupedCard
import com.mailhub.app.ui.components.IosDivider
import com.mailhub.app.ui.components.IosSearchField
import com.mailhub.app.ui.components.IosToolbar
import com.mailhub.app.ui.components.iosClickable

/**
 * Import senders from mail already on the device — **one row at a time**.
 *
 * The first version imported everything in one tap. Real mailboxes make that a bad deal: an
 * inbox quickly yields hundreds of newsletters, no-reply robots and one-off notifications, and
 * they all end up ranked above actual people in the recipient suggestions. Ticking rows (sorted
 * by how much mail they sent) keeps the address book worth completing from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactImportScreen(
    onBack: () -> Unit,
    onImported: (Int) -> Unit
) {
    val vm: ContactImportViewModel = viewModel(
        factory = viewModelFactory {
            initializer { ContactImportViewModel(AppGraph.container.repo) }
        }
    )
    val ui by vm.ui.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }

    val visible = remember(ui.candidates, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) ui.candidates
        else ui.candidates.filter {
            it.address.lowercase().contains(q) || it.label.lowercase().contains(q)
        }
    }

    LaunchedEffect(ui.imported) {
        ui.imported?.let {
            onImported(it)
        }
    }

    Scaffold(
        topBar = {
            Column {
                IosToolbar(
                    title = "导入联系人",
                    onBack = onBack,
                    actions = {
                        if (ui.candidates.isNotEmpty()) {
                            TextButton(onClick = vm::toggleAll) {
                                Text(if (ui.allSelected) "全不选" else "全选")
                            }
                        }
                    }
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        },
        bottomBar = {
            if (ui.candidates.isNotEmpty()) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.navigationBarsPadding()) {
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "已选 ${ui.selected.size} / ${ui.candidates.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { vm.importSelected { } },
                            enabled = ui.selected.isNotEmpty() && !ui.importing
                        ) {
                            if (ui.importing) {
                                CircularProgressIndicator(
                                    Modifier.width(16.dp).height(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("导入中…")
                            } else {
                                Text("导入 ${ui.selected.size} 位")
                            }
                        }
                    }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            if (ui.candidates.isNotEmpty()) {
                IosSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "搜索姓名或邮箱",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                Text(
                    "仅导入勾选的联系人；垃圾邮件与草稿不在候选中。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
                )
            }

            when {
                ui.loading -> Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("正在整理来信人…", style = MaterialTheme.typography.bodySmall)
                }

                ui.candidates.isEmpty() -> EmptyState(
                    icon = Icons.Filled.Search,
                    title = "没有可导入的联系人",
                    message = "来信人已全部在通讯录中，或尚未同步邮件。",
                    primaryLabel = "返回",
                    onPrimary = onBack
                )

                visible.isEmpty() -> EmptyState(
                    icon = Icons.Filled.Search,
                    title = "没有匹配的发件人",
                    message = "换个关键词试试。"
                )

                else -> LazyColumn(Modifier.weight(1f)) {
                    item(key = "candidates") {
                        GroupedCard {
                            visible.forEachIndexed { index, candidate ->
                                CandidateRow(
                                    candidate = candidate,
                                    checked = candidate.address in ui.selected,
                                    onToggle = { vm.toggle(candidate.address) }
                                )
                                if (index != visible.lastIndex) IosDivider(startInset = 66.dp)
                            }
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }

            ui.error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun CandidateRow(candidate: ContactCandidate, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .iosClickable(onClick = onToggle)
            .heightIn(min = 56.dp)
            .padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        AccountAvatar(
            label = candidate.label,
            colorSeed = candidate.address.lowercase().hashCode(),
            size = 32.dp
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                candidate.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                candidate.address,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                "${candidate.mailCount} 封",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (candidate.lastAt > 0) {
                Text(
                    TimeFmt.relative(candidate.lastAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
