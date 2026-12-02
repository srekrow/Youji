package com.mailhub.app.ui.files

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mailhub.app.AppGraph
import com.mailhub.app.data.entity.AttachmentRow
import com.mailhub.app.ui.TimeFmt
import com.mailhub.app.ui.components.EmptyState
import com.mailhub.app.ui.components.ErrorBanner
import com.mailhub.app.ui.components.GroupedCard
import com.mailhub.app.ui.components.IosDivider
import com.mailhub.app.ui.components.IosToolbar
import com.mailhub.app.ui.components.LargeTitleBlock
import com.mailhub.app.ui.components.PillTab
import com.mailhub.app.ui.components.iosClickable
import java.io.File

@Composable
fun FilesScreen(onOpenMessage: (String) -> Unit) {
    val vm: FilesViewModel = viewModel(
        factory = viewModelFactory { initializer { FilesViewModel(AppGraph.container.repo) } }
    )
    val attachments by vm.attachments.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val accountFilter by vm.accountFilter.collectAsStateWithLifecycle()
    val onlyImages by vm.onlyImages.collectAsStateWithLifecycle()
    val opening by vm.opening.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val listState = rememberLazyListState()
    val collapsed by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 36
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { IosToolbar(title = "附件", showTitle = collapsed) }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            error?.let {
                ErrorBanner(
                    error = it,
                    onDismiss = vm::dismissError,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            if (attachments.isEmpty()) {
                Column(Modifier.fillMaxSize()) {
                    LargeTitleBlock("附件", "0 个附件")
                    EmptyState(
                        icon = Icons.Filled.AttachFile,
                        title = "暂无附件",
                        message = "同步邮件后，附件会出现在这里。"
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize()
                ) {
                    item(key = "files-title") {
                        LargeTitleBlock("附件", "${attachments.size} 个附件")
                    }
                    item(key = "files-filter") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PillTab(
                                label = "全部账号",
                                selected = accountFilter == null,
                                onClick = { vm.setAccount(null) }
                            )
                            accounts.forEach { account ->
                                PillTab(
                                    label = account.displayName,
                                    selected = accountFilter == account.id,
                                    onClick = { vm.setAccount(account.id) }
                                )
                            }
                            PillTab(
                                label = "只看图片",
                                selected = onlyImages,
                                onClick = { vm.toggleOnlyImages() }
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    item(key = "files-list") {
                        GroupedCard {
                            attachments.forEachIndexed { index, row ->
                                AttachmentRowItem(
                                    row = row,
                                    busy = opening == row.attachment.id,
                                    onClick = {
                                        vm.open(row.attachment.id) { file, mime ->
                                            openFile(context, file, mime)
                                        }
                                    },
                                    onOpenMessage = { onOpenMessage(row.attachment.messageId) }
                                )
                                if (index != attachments.lastIndex) IosDivider(startInset = 68.dp)
                            }
                        }
                    }
                    item { Spacer(Modifier.height(88.dp)) }
                }
            }
        }
    }
}

@Composable
private fun AttachmentRowItem(
    row: AttachmentRow,
    busy: Boolean,
    onClick: () -> Unit,
    onOpenMessage: () -> Unit
) {
    val attachment = row.attachment
    val isImage = attachment.mimeType.startsWith("image/")
    Row(
        Modifier
            .fillMaxWidth()
            .iosClickable(onClick = onClick)
            .heightIn(min = 62.dp)
            .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (isImage) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    else MaterialTheme.colorScheme.surfaceVariant
                ),
            contentAlignment = Alignment.Center
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    imageVector = when {
                        isImage -> Icons.Filled.Image
                        attachment.mimeType.contains("pdf") || attachment.mimeType.startsWith("text/") ->
                            Icons.Filled.Description
                        else -> Icons.Filled.AttachFile
                    },
                    contentDescription = null,
                    tint = if (isImage) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                attachment.fileName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = buildString {
                    append(TimeFmt.fileSize(attachment.sizeBytes))
                    append(" · ")
                    append(TimeFmt.listTime(row.receivedAt))
                    if (!row.subject.isNullOrBlank()) {
                        append(" · ")
                        append(row.subject)
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onOpenMessage, modifier = Modifier.size(44.dp)) {
            Icon(
                Icons.Filled.MailOutline,
                contentDescription = "查看所在邮件",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

private fun openFile(context: android.content.Context, file: File, mime: String) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "打开附件"))
    }
}
