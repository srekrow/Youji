package com.mailhub.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mailhub.app.ui.components.iosClickable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mailhub.app.AppContainer
import com.mailhub.app.core.DiagLog
import com.mailhub.app.ui.accounts.AccountDetailScreen
import com.mailhub.app.ui.accounts.AccountsScreen
import com.mailhub.app.ui.accounts.AddAccountScreen
import com.mailhub.app.ui.compose.ComposeScreen
import com.mailhub.app.ui.contacts.ContactImportScreen
import com.mailhub.app.ui.contacts.ContactsScreen
import com.mailhub.app.ui.detail.MessageDetailScreen
import com.mailhub.app.ui.files.FilesScreen
import com.mailhub.app.ui.groups.GroupsScreen
import com.mailhub.app.ui.inbox.InboxScreen
import com.mailhub.app.ui.settings.BackupScreen
import com.mailhub.app.ui.settings.SettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext

object Routes {
    const val INBOX = "inbox?accountId={accountId}&folder={folder}&groupId={groupId}"
    const val INBOX_BASE = "inbox"
    const val ACCOUNTS = "accounts"
    const val FILES = "files"
    const val SETTINGS = "settings"
    const val MESSAGE = "message/{messageId}"
    const val ACCOUNT_DETAIL = "account/{accountId}"
    const val ADD_ACCOUNT = "add-account"
    const val BACKUP = "settings/backup"
    const val GROUPS = "settings/groups"
    const val CONTACTS = "settings/contacts"
    const val CONTACT_IMPORT = "settings/contacts/import"
    const val COMPOSE = "compose?accountId={accountId}&to={to}&subject={subject}"

    fun inbox(accountId: String? = null, folder: String? = null, groupId: String? = null): String {
        val params = buildList {
            if (accountId != null) add("accountId=$accountId")
            if (folder != null) add("folder=${java.net.URLEncoder.encode(folder, "UTF-8")}")
            if (groupId != null) add("groupId=$groupId")
        }
        return if (params.isEmpty()) INBOX_BASE else "$INBOX_BASE?" + params.joinToString("&")
    }

    fun message(id: String) = "message/" + java.net.URLEncoder.encode(id, "UTF-8")

    fun account(id: String) = "account/$id"

    fun compose(accountId: String? = null, to: String? = null, subject: String? = null): String {
        val params = buildList {
            if (accountId != null) add("accountId=$accountId")
            if (to != null) add("to=${java.net.URLEncoder.encode(to, "UTF-8")}")
            if (subject != null) add("subject=${java.net.URLEncoder.encode(subject, "UTF-8")}")
        }
        return if (params.isEmpty()) "compose" else "compose?" + params.joinToString("&")
    }
}

private data class TabItem(val label: String, val route: String, val icon: ImageVector)

/**
 * iOS tab bar: 50dp of icons and 10sp labels on a translucent surface, with a hairline instead
 * of a shadow. Colour is never the only selected cue — the icon and label also gain weight.
 */
@Composable
private fun IosTabBar(
    tabs: List<TabItem>,
    currentRoute: String,
    unread: Int,
    onSelect: (TabItem) -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f)) {
        Column {
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .height(50.dp)
            ) {
                tabs.forEach { tab ->
                    val selected = currentRoute.startsWith(tab.route)
                    val tint = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .semantics {
                                this.selected = selected
                                role = Role.Tab
                            }
                            .iosClickable { onSelect(tab) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box {
                            Icon(
                                tab.icon,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(24.dp)
                            )
                            if (tab.route == Routes.INBOX_BASE && unread > 0) {
                                Box(
                                    Modifier
                                        .offset(x = 11.dp, y = (-5).dp)
                                        .clip(androidx.compose.foundation.shape.CircleShape)
                                        .background(MaterialTheme.colorScheme.error)
                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = if (unread > 99) "99+" else "$unread",
                                        color = MaterialTheme.colorScheme.onError,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        Text(
                            text = tab.label,
                            color = tint,
                            fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
        }
    }
}

/** Saved-state key carrying "how many contacts the import screen added" back to the list. */
private const val KEY_CONTACTS_IMPORTED = "contactsImported"

@Composable
fun AppRoot(
    container: AppContainer,
    shareRequests: kotlinx.coroutines.flow.Flow<IncomingShare> = kotlinx.coroutines.flow.emptyFlow()
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: Routes.INBOX_BASE
    val unread by container.repo.totalUnread().collectAsStateWithLifecycle(initialValue = 0)

    // Files shared from other apps land in cache/outbox, then open a prefilled draft. Copying
    // happens here (not in the compose screen) because the URI grant belongs to the activity.
    // Keyed on the flow: this collector must outlive the whole copy + navigate sequence, and a
    // single bad share must not kill it for the rest of the session.
    val context = LocalContext.current
    LaunchedEffect(shareRequests) {
        shareRequests.collect { request ->
            val files = runCatching { ShareIntake.materialize(context, request.uris) }
                .onFailure { DiagLog.w("Share", "materialize failed", it) }
                .getOrDefault(emptyList())
            val notice = when {
                request.uris.isEmpty() -> null
                files.isEmpty() -> "分享的 ${request.uris.size} 个文件无法读取，可能是来源应用没有授予读取权限。"
                files.size < request.uris.size -> "有 ${request.uris.size - files.size} 个文件没能读取，其余已添加为附件。"
                else -> null
            }
            ComposeDraft.put(
                ComposeDraft.Pending(
                    files = files,
                    body = request.text,
                    subject = request.subject,
                    notice = notice
                )
            )
            runCatching { navController.navigate(Routes.compose()) }
                .onFailure { DiagLog.w("Share", "open compose failed", it) }
        }
    }

    val tabs = listOf(
        TabItem("收件箱", Routes.INBOX_BASE, Icons.Filled.Inbox),
        TabItem("邮箱", Routes.ACCOUNTS, Icons.Filled.MailOutline),
        TabItem("附件", Routes.FILES, Icons.Filled.AttachFile),
        TabItem("设置", Routes.SETTINGS, Icons.Filled.Settings)
    )

    // Detail flows hide the bottom bar: one clear hierarchy level at a time.
    val showBar = currentRoute.startsWith("inbox") ||
        currentRoute == Routes.ACCOUNTS ||
        currentRoute == Routes.FILES ||
        currentRoute == Routes.SETTINGS

    Scaffold(
        // The tab bar owns the bottom edge, so screens only receive the top inset.
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (showBar) {
                IosTabBar(
                    tabs = tabs,
                    currentRoute = currentRoute,
                    unread = unread,
                    onSelect = { tab ->
                        navController.navigate(tab.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Routes.INBOX_BASE,
            modifier = Modifier.padding(padding)
        ) {
            composable(
                route = Routes.INBOX,
                arguments = listOf(
                    navArgument("accountId") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("folder") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("groupId") { type = NavType.StringType; nullable = true; defaultValue = null }
                )
            ) { entry ->
                InboxScreen(
                    accountId = entry.arguments?.getString("accountId"),
                    initialFolder = entry.arguments?.getString("folder")?.let {
                        java.net.URLDecoder.decode(it, "UTF-8")
                    },
                    groupId = entry.arguments?.getString("groupId"),
                    onOpenMessage = { navController.navigate(Routes.message(it)) },
                    onCompose = { account -> navController.navigate(Routes.compose(account)) },
                    onManageGroups = { navController.navigate(Routes.GROUPS) },
                    onAddAccount = { navController.navigate(Routes.ADD_ACCOUNT) }
                )
            }

            composable(Routes.ACCOUNTS) {
                AccountsScreen(
                    onOpenAccount = { navController.navigate(Routes.account(it)) },
                    onAddAccount = { navController.navigate(Routes.ADD_ACCOUNT) }
                )
            }

            composable(
                route = Routes.MESSAGE,
                arguments = listOf(navArgument("messageId") { type = NavType.StringType })
            ) { entry ->
                MessageDetailScreen(
                    messageId = java.net.URLDecoder.decode(
                        entry.arguments?.getString("messageId").orEmpty(), "UTF-8"
                    ),
                    onBack = { navController.popBackStack() },
                    onCompose = { to, subject ->
                        navController.navigate(Routes.compose(to = to, subject = subject))
                    },
                    onEditDraft = { payload ->
                        // Same hand-off the share flow uses: copy into the draft slot, then open
                        // a compose screen that is already filled in.
                        ComposeDraft.put(
                            ComposeDraft.Pending(
                                files = payload.files,
                                body = payload.body,
                                subject = payload.subject,
                                to = payload.to,
                                cc = payload.cc,
                                accountId = payload.accountId,
                                draftMessageId = payload.draftMessageId
                            )
                        )
                        navController.navigate(Routes.compose(accountId = payload.accountId))
                    },
                    onOpenAttachmentMessage = { navController.navigate(Routes.message(it)) }
                )
            }

            composable(
                route = Routes.ACCOUNT_DETAIL,
                arguments = listOf(navArgument("accountId") { type = NavType.StringType })
            ) { entry ->
                AccountDetailScreen(
                    accountId = entry.arguments?.getString("accountId").orEmpty(),
                    onBack = { navController.popBackStack() },
                    onOpenFolder = { accountId, folder ->
                        navController.navigate(Routes.inbox(accountId = accountId, folder = folder))
                    }
                )
            }

            composable(Routes.ADD_ACCOUNT) {
                AddAccountScreen(
                    onBack = { navController.popBackStack() },
                    onDone = {
                        navController.popBackStack(Routes.ACCOUNTS, inclusive = false)
                    }
                )
            }

            composable(Routes.FILES) {
                FilesScreen(onOpenMessage = { navController.navigate(Routes.message(it)) })
            }

            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onBackup = { navController.navigate(Routes.BACKUP) },
                    onGroups = { navController.navigate(Routes.GROUPS) },
                    onContacts = { navController.navigate(Routes.CONTACTS) }
                )
            }

            composable(Routes.CONTACTS) { entry ->
                val imported by entry.savedStateHandle
                    .getStateFlow<Int?>(KEY_CONTACTS_IMPORTED, null)
                    .collectAsState()
                ContactsScreen(
                    onBack = { navController.popBackStack() },
                    onImport = { navController.navigate(Routes.CONTACT_IMPORT) },
                    importedCount = imported,
                    onImportHandled = { entry.savedStateHandle.remove<Int>(KEY_CONTACTS_IMPORTED) }
                )
            }

            composable(Routes.CONTACT_IMPORT) {
                ContactImportScreen(
                    onBack = { navController.popBackStack() },
                    onImported = { count ->
                        // Handed back through the previous entry so the list screen can confirm
                        // the result in a snackbar after it reappears.
                        navController.previousBackStackEntry
                            ?.savedStateHandle
                            ?.set(KEY_CONTACTS_IMPORTED, count)
                        navController.popBackStack()
                    }
                )
            }

            composable(Routes.BACKUP) {
                BackupScreen(onBack = { navController.popBackStack() })
            }

            composable(Routes.GROUPS) {
                GroupsScreen(onBack = { navController.popBackStack() })
            }

            composable(
                route = Routes.COMPOSE,
                arguments = listOf(
                    navArgument("accountId") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("to") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("subject") { type = NavType.StringType; nullable = true; defaultValue = null }
                )
            ) { entry ->
                ComposeScreen(
                    initialAccountId = entry.arguments?.getString("accountId"),
                    initialTo = entry.arguments?.getString("to")?.let {
                        java.net.URLDecoder.decode(it, "UTF-8")
                    },
                    initialSubject = entry.arguments?.getString("subject")?.let {
                        java.net.URLDecoder.decode(it, "UTF-8")
                    },
                    onBack = { navController.popBackStack() },
                    onSent = { navController.popBackStack() }
                )
            }
        }
    }
}
