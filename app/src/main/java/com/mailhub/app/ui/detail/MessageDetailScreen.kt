package com.mailhub.app.ui.detail

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil.compose.AsyncImage
import com.mailhub.app.AppGraph
import com.mailhub.app.data.entity.AttachmentEntity
import com.mailhub.app.data.entity.MessageEntity
import com.mailhub.app.mail.translate.TranslationLanguages
import com.mailhub.app.ui.TimeFmt
import com.mailhub.app.ui.components.AccountAvatar
import com.mailhub.app.ui.components.ConfirmDeleteDialog
import com.mailhub.app.ui.components.ErrorBanner
import com.mailhub.app.ui.components.IosToolbar
import com.mailhub.app.ui.components.LoadingList
import com.mailhub.app.ui.components.MoveToSheet
import com.mailhub.app.ui.components.iosClickable
import java.io.File

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MessageDetailScreen(
    messageId: String,
    onBack: () -> Unit,
    onCompose: (to: String, subject: String) -> Unit,
    onEditDraft: (com.mailhub.app.mail.DraftPayload) -> Unit,
    onOpenAttachmentMessage: (String) -> Unit
) {
    val vm: MessageDetailViewModel = viewModel(
        key = "msg-$messageId",
        factory = viewModelFactory {
            initializer { MessageDetailViewModel(AppGraph.container.repo, messageId) }
        }
    )
    val message by vm.message.collectAsStateWithLifecycle()
    val attachments by vm.attachments.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val downloading by vm.downloading.collectAsStateWithLifecycle()
    val preview by vm.preview.collectAsStateWithLifecycle()
    val deleting by vm.deleting.collectAsStateWithLifecycle()
    val moving by vm.moving.collectAsStateWithLifecycle()
    val archiving by vm.archiving.collectAsStateWithLifecycle()
    val loadingDraft by vm.loadingDraft.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val translation by vm.translation.collectAsStateWithLifecycle()
    val showTranslation by vm.showTranslation.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var moveOpen by remember { mutableStateOf(false) }
    var langOpen by remember { mutableStateOf(false) }

    // The row can vanish under the reader — deleted on another client, or this very draft was
    // just replaced by its new copy. Leaving the user on an empty screen is worse than popping.
    LaunchedEffect(message, loading, error) {
        if (!loading && message == null && error == null) onBack()
    }

    Scaffold(
        topBar = {
            IosToolbar(
                title = message?.subject ?: "邮件",
                onBack = onBack,
                actions = {
                    IconButton(onClick = vm::toggleStar) {
                        Icon(
                            if (message?.isFlagged == true) Icons.Filled.Star else Icons.Filled.StarBorder,
                            contentDescription = "星标",
                            tint = if (message?.isFlagged == true) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "更多")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("标为未读") },
                                onClick = {
                                    menuOpen = false
                                    vm.markUnread()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("移动到文件夹…") },
                                leadingIcon = {
                                    Icon(Icons.Filled.DriveFileMove, contentDescription = null)
                                },
                                enabled = !moving,
                                onClick = {
                                    menuOpen = false
                                    moveOpen = true
                                }
                            )
                            if (vm.isDraft) {
                                DropdownMenuItem(
                                    text = { Text("继续编辑") },
                                    leadingIcon = {
                                        Icon(Icons.Filled.Edit, contentDescription = null)
                                    },
                                    enabled = !loadingDraft,
                                    onClick = {
                                        menuOpen = false
                                        vm.continueEditing(onEditDraft)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("归档") },
                                leadingIcon = {
                                    Icon(Icons.Filled.Archive, contentDescription = null)
                                },
                                enabled = !archiving,
                                onClick = {
                                    menuOpen = false
                                    vm.archive(onBack)
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        when {
                                            translation is MessageDetailViewModel.TranslationState.Loading -> "正在翻译…"
                                            else -> "翻译邮件"
                                        }
                                    )
                                },
                                leadingIcon = {
                                    Icon(Icons.Filled.Translate, contentDescription = null)
                                },
                                enabled = translation !is MessageDetailViewModel.TranslationState.Loading,
                                onClick = {
                                    menuOpen = false
                                    vm.translate()
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (vm.fromCache) "重新从服务器获取正文"
                                        else "重新获取正文"
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    vm.reload()
                                }
                            )
                        }
                    }
                    IconButton(
                        onClick = { confirmDelete = true },
                        enabled = !deleting
                    ) {
                        if (deleting) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = "删除邮件")
                        }
                    }
                }
            )
        },
        bottomBar = {
            if (message != null) {
                val translated = translation is MessageDetailViewModel.TranslationState.Done
                DetailActionBar(
                    onReply = {
                        onCompose(
                            message!!.fromAddress.orEmpty(),
                            replySubject(message!!.subject)
                        )
                    },
                    onNewMail = {
                        onCompose(
                            message!!.fromAddress.orEmpty(),
                            ""
                        )
                    },
                    translateLabel = when {
                        translation is MessageDetailViewModel.TranslationState.Loading -> "翻译中"
                        !translated -> "翻译"
                        showTranslation -> "原文"
                        else -> "译文"
                    },
                    translateEnabled = translation !is MessageDetailViewModel.TranslationState.Loading,
                    onTranslate = {
                        if (translated) vm.toggleTranslation() else vm.translate()
                    }
                )
            }
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            error?.let {
                ErrorBanner(
                    error = it,
                    onRetry = vm::retryLastFailure,
                    onDismiss = vm::dismissError,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }

            val msg = message
            when {
                msg == null && loading -> LoadingList(rows = 6)

                msg == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("邮件不存在", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                else -> Column(Modifier.fillMaxSize()) {
                    MessageHeader(msg, account?.displayName, account?.colorSeed ?: 0)

                    if (attachments.any { !it.isInline }) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            attachments.filter { !it.isInline }.forEach { attachment ->
                                AttachmentChip(
                                    attachment = attachment,
                                    busy = downloading == attachment.id,
                                    onClick = { vm.download(attachment) }
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    if (loading) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("正在从服务器取回正文…", style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    val translated = (translation as? MessageDetailViewModel.TranslationState.Done)?.result

                    if (translation is MessageDetailViewModel.TranslationState.Loading) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("正在翻译…", style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    if (translated != null) {
                        TranslationBar(
                            result = translated,
                            showingTranslation = showTranslation,
                            onToggle = vm::toggleTranslation,
                            onChangeLanguage = { langOpen = true }
                        )
                    }

                    Box(Modifier.weight(1f)) {
                        if (showTranslation && translated != null) {
                            // Plain text on purpose: a translated HTML body would need the whole
                            // markup translated, and layout would break in ways the reader
                            // cannot tell apart from a bad translation.
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp)
                            ) {
                                SelectionContainer {
                                    Text(translated.text, style = MaterialTheme.typography.bodyLarge)
                                }
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    "由${translated.engine.shortLabel}翻译，仅供参考。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            val html = msg.bodyHtml
                            if (!html.isNullOrBlank()) {
                                HtmlBody(
                                    html = html,
                                    dark = dark,
                                    blockRemoteImages = true,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Column(
                                    Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(16.dp)
                                ) {
                                    Text(
                                        text = msg.bodyText ?: if (loading) "" else "（正文为空）",
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        ConfirmDeleteDialog(
            count = 1,
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                vm.delete(onBack)
            }
        )
    }

    if (langOpen) {
        val current = (translation as? MessageDetailViewModel.TranslationState.Done)?.result?.target
        AlertDialog(
            onDismissRequest = { langOpen = false },
            title = { Text("翻译成") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TranslationLanguages.options.forEach { (code, label) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    langOpen = false
                                    vm.translate(code)
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = current == code,
                                onClick = {
                                    langOpen = false
                                    vm.translate(code)
                                }
                            )
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    langOpen = false
                    vm.dismissTranslation()
                }) { Text("关闭译文") }
            },
            dismissButton = {
                TextButton(onClick = { langOpen = false }) { Text("取消") }
            }
        )
    }

    if (moveOpen) {
        MoveToSheet(
            folders = folders,
            currentPaths = setOfNotNull(message?.folderPath),
            busy = moving,
            title = "移动邮件到",
            onDismiss = { moveOpen = false },
            onPick = { folder ->
                moveOpen = false
                vm.moveTo(folder.path, onBack)
            }
        )
    }

    when (val state = preview) {
        is MessageDetailViewModel.PreviewState.None -> Unit
        is MessageDetailViewModel.PreviewState.Ready -> {
            val attachment = state.attachment
            when {
                attachment.mimeType.startsWith("image/") -> ImagePreviewDialog(
                    file = state.file,
                    title = attachment.fileName,
                    onDismiss = vm::dismissPreview
                )
                attachment.mimeType.startsWith("text/") || attachment.mimeType == "application/pdf" ->
                    TextPreviewDialog(
                        file = state.file,
                        title = attachment.fileName,
                        onDismiss = vm::dismissPreview,
                        onOpenExternal = { openFile(context, state.file, attachment.mimeType) }
                    )
                else -> androidx.compose.runtime.LaunchedEffect(state.file) {
                    openFile(context, state.file, attachment.mimeType)
                    vm.dismissPreview()
                }
            }
        }
    }
}

@Composable
private fun MessageHeader(message: MessageEntity, accountName: String?, colorSeed: Int) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            text = message.subject ?: "(无主题)",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.Top) {
            AccountAvatar(
                label = message.fromName ?: message.fromAddress ?: "?",
                colorSeed = colorSeed,
                size = 40.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = message.fromName ?: message.fromAddress ?: "未知发件人",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (accountName != null) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "· $accountName",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                Text(
                    text = message.fromAddress ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = buildString {
                        append(TimeFmt.fullTime(message.receivedAt))
                        if (!message.toAddresses.isNullOrBlank()) {
                            append("  ·  收件人：").append(message.toAddresses)
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun AttachmentChip(attachment: AttachmentEntity, busy: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .iosClickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        } else {
            Icon(
                if (attachment.mimeType == "application/pdf") Icons.Filled.Description else Icons.Filled.AttachFile,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
        }
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                attachment.fileName,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                TimeFmt.fileSize(attachment.sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * HTML mail in a sandboxed WebView: JavaScript off, remote images blocked until the reader
 * asks for them. That is both a privacy guard (tracking pixels) and a bandwidth guard.
 */
@Composable
private fun HtmlBody(
    html: String,
    dark: Boolean,
    blockRemoteImages: Boolean,
    modifier: Modifier = Modifier
) {
    var allowImages by remember(html) { mutableStateOf(!blockRemoteImages) }
    var lastKey by remember { mutableStateOf("") }
    val hasImages = remember(html) { html.contains("<img", ignoreCase = true) }

    Column(modifier) {
        if (hasImages && !allowImages) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "远程图片已阻止，避免被追踪",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { allowImages = true }) { Text("显示图片") }
                }
            }
        }

        val wrapped = buildString {
            append("<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
            append("<style>")
            append("body{margin:0;padding:12px 16px 24px;font-family:-apple-system,'Noto Sans SC',sans-serif;font-size:15px;line-height:1.65;")
            append(if (dark) "color:#E7EAF0;background:transparent;" else "color:#14171C;background:transparent;")
            append("word-break:break-word}")
            append("img,video,table{max-width:100%;height:auto}")
            append("a{color:").append(if (dark) "#7FB0FF" else "#1F63D6").append("}")
            append("blockquote{border-left:3px solid #8884;margin:8px 0;padding-left:10px;color:#999}")
            append("pre{white-space:pre-wrap;font-size:13px}")
            append("</style></head><body>")
            append(html)
            append("</body></html>")
        }

        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(AndroidColor.TRANSPARENT)
                    settings.javaScriptEnabled = false
                    settings.domStorageEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    // Keep the reader on the message: links open in the system browser instead of
                    // replacing the email inside this WebView (where there is no back button).
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val uri = request?.url ?: return true
                            val scheme = uri.scheme?.lowercase()
                            if (scheme == "http" || scheme == "https" ||
                                scheme == "mailto" || scheme == "tel"
                            ) {
                                val context = view?.context ?: ctx
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, uri).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                }
                            }
                            return true
                        }
                    }
                }
            },
            update = { web ->
                val key = "$dark|$allowImages|${html.hashCode()}"
                if (key != lastKey) {
                    lastKey = key
                    web.settings.blockNetworkLoads = !allowImages
                    web.loadDataWithBaseURL(null, wrapped, "text/html; charset=utf-8", "UTF-8", null)
                }
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}

private fun replySubject(subject: String?): String {
    val base = subject?.trim().orEmpty()
    if (base.isEmpty()) return "Re: "
    return if (base.startsWith("Re:", ignoreCase = true)) base else "Re: $base"
}

private fun openFile(context: android.content.Context, file: File, mime: String) {
    if (!file.exists()) return
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "打开附件"))
    }
}

@Composable
private fun ImagePreviewDialog(file: File, title: String, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(12.dp)) {
                AsyncImage(
                    model = file,
                    contentDescription = title,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(360.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                )
                Spacer(Modifier.height(8.dp))
                Text(title, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
}

@Composable
private fun TextPreviewDialog(
    file: File,
    title: String,
    onDismiss: () -> Unit,
    onOpenExternal: () -> Unit
) {
    val content = remember(file) {
        runCatching {
            if (file.length() > 512 * 1024) "文件较大，请使用“用其他应用打开”。"
            else file.readText().take(20_000)
        }.getOrDefault("无法以文本方式预览。")
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(16.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier
                        .height(320.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(content, style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onOpenExternal) {
                        Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("用其他应用打开")
                    }
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
}

/**
 * Sits between the header and the body once a translation exists: which languages are involved,
 * a way to switch language without digging into the menu again, and a one-tap way back to the
 * original — the original is never destroyed, only hidden.
 */
@Composable
private fun TranslationBar(
    result: com.mailhub.app.mail.translate.TranslationResult,
    showingTranslation: Boolean,
    onToggle: () -> Unit,
    onChangeLanguage: () -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.Translate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "译文 · ${TranslationLanguages.label(result.detected)} → " +
                        "${TranslationLanguages.label(result.target)} · ${result.engine.shortLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                TextButton(onClick = onChangeLanguage) { Text("换语言") }
                TextButton(onClick = onToggle) {
                    Text(if (showingTranslation) "看原文" else "看译文")
                }
            }
            // Only present when the preferred channel failed — a silent switch would leave the
            // reader wondering why a Microsoft channel produced a DeepL translation.
            result.fallbackReason?.let { reason ->
                Text(
                    "$reason，已改用 ${result.engine.shortLabel}。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(start = 24.dp, end = 12.dp, bottom = 6.dp)
                )
            }
        }
    }
}

/** Reading actions, one thumb-reachable row. Icons carry labels, so nothing needs discovery. */
@Composable
private fun DetailActionBar(
    onReply: () -> Unit,
    onNewMail: () -> Unit,
    translateLabel: String,
    translateEnabled: Boolean,
    onTranslate: () -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(vertical = 2.dp)
            ) {
                DetailAction(Icons.AutoMirrored.Filled.Reply, "回复", onReply)
                DetailAction(Icons.Filled.Edit, "新邮件", onNewMail)
                DetailAction(
                    icon = Icons.Filled.Translate,
                    label = translateLabel,
                    enabled = translateEnabled,
                    onClick = onTranslate
                )
            }
        }
    }
}

@Composable
private fun RowScope.DetailAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    Column(
        Modifier
            .weight(1f)
            .iosClickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (enabled) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(23.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outline
        )
    }
}
