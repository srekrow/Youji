package com.mailhub.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mailhub.app.data.entity.MessageRow
import com.mailhub.app.ui.TimeFmt
import com.mailhub.app.ui.theme.accountColor

/**
 * One message row, following the iOS Mail hierarchy:
 *
 *   sender (17) · time (13)  →  subject (15)  →  two lines of preview (15, secondary)
 *
 * Unread is conveyed by a blue dot **and** a heavier sender weight, never by colour alone.
 * The account colour lives in a 6dp dot rather than a full avatar: in a unified inbox the
 * question is "which mailbox", not "who is this person".
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageListItem(
    row: MessageRow,
    showAccountBadge: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    onToggleStar: (() -> Unit)? = null,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val message = row.message
    val unread = !message.isRead
    val sender = message.fromName?.takeIf { it.isNotBlank() }
        ?: message.fromAddress?.substringBefore('@')
        ?: "未知发件人"
    val haptic = LocalHapticFeedback.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.09f)
                else androidx.compose.ui.graphics.Color.Transparent
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick?.invoke()
                }
            )
            .heightIn(min = if (compact) 56.dp else 72.dp)
            .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        // Fixed left gutter: unread dot, checkbox, or nothing. Keep it narrow so text aligns.
        Box(Modifier.width(20.dp).padding(top = 6.dp), contentAlignment = Alignment.TopStart) {
            when {
                selectionMode -> Checkbox(
                    checked = selected,
                    onCheckedChange = { onClick() },
                    colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.size(22.dp)
                )
                unread -> Box(
                    Modifier
                        .size(9.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
            }
        }

        Spacer(Modifier.width(8.dp))

        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showAccountBadge) {
                    Box(
                        Modifier
                            .padding(end = 5.dp)
                            .size(6.dp)
                            .background(accountColor(row.accountColor), CircleShape)
                    )
                }
                Text(
                    text = sender,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = TimeFmt.listTime(message.receivedAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(1.dp))

            Text(
                text = message.subject?.takeIf { it.isNotBlank() } ?: "(无主题)",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (unread) FontWeight.Medium else FontWeight.Normal,
                color = if (unread) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (!compact) {
                val preview = message.snippet?.takeIf { it.isNotBlank() }
                if (preview != null) {
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (message.hasAttachments) {
                Icon(
                    Icons.Filled.AttachFile,
                    contentDescription = "含附件",
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (onToggleStar != null && !selectionMode) {
                IconButton(onClick = onToggleStar, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = if (message.isFlagged) Icons.Filled.Star else Icons.Filled.StarBorder,
                        contentDescription = if (message.isFlagged) "取消星标" else "加星标",
                        tint = if (message.isFlagged) ColorStar
                        else MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else {
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}

private val ColorStar = androidx.compose.ui.graphics.Color(0xFFFFB300)
