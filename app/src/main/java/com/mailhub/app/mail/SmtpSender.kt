package com.mailhub.app.mail

import com.mailhub.app.core.DiagLog
import com.mailhub.app.core.prettyName
import java.io.File
import java.util.Date
import java.util.Properties
import javax.activation.DataHandler
import javax.mail.Message
import javax.mail.Session
import javax.mail.Transport
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.util.ByteArrayDataSource

/**
 * SMTP sender. Same auth matrix as IMAP (password / app password / XOAUTH2).
 * A copy is appended to the server's Sent folder when the provider exposes one, because
 * plain SMTP submission does not do that automatically.
 */
class SmtpSender(
    private val cfg: MailServerConfig,
    private val email: String,
    private val credential: MailCredential
) {

    private fun properties(): Properties = Properties().apply {
        put("mail.smtp.connectiontimeout", "20000")
        put("mail.smtp.timeout", "60000")
        put("mail.smtp.writetimeout", "60000")
        put("mail.smtp.ssl.checkserveridentity", "true")
        put("mail.smtp.ssl.protocols", "TLSv1.2 TLSv1.3")
        when (cfg.smtpSecurity) {
            TransportSecurity.SSL -> put("mail.smtp.ssl.enable", "true")
            TransportSecurity.STARTTLS -> {
                put("mail.smtp.starttls.enable", "true")
                put("mail.smtp.starttls.required", "true")
            }
            TransportSecurity.NONE -> put("mail.smtp.ssl.enable", "false")
        }
        if (credential.isOAuth) {
            put("mail.smtp.auth.mechanisms", "XOAUTH2")
            put("mail.smtp.auth.login.disable", "true")
            put("mail.smtp.auth.plain.disable", "true")
        }
    }

    private fun session(): Session = Session.getInstance(properties()).apply { debug = false }

    /** Opens an authenticated session without sending anything. Used by "测试连接". */
    fun verify() {
        val transport = session().getTransport("smtp")
        try {
            transport.connect(cfg.smtpHost, cfg.smtpPort, email, credential.loginSecret)
        } finally {
            runCatching { transport.close() }
        }
    }

    /**
     * Sends the message and returns it, so the caller can decide when (or whether) to file a
     * copy in the server's Sent folder. Doing that here meant every send paid for a second
     * full IMAP handshake before the UI heard "已发送".
     */
    fun send(
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        subject: String,
        textBody: String,
        htmlBody: String?,
        attachments: List<File>
    ): MimeMessage {
        val message = buildMessage(to, cc, bcc, subject, textBody, htmlBody, attachments)

        val transport = session().getTransport("smtp")
        try {
            transport.connect(cfg.smtpHost, cfg.smtpPort, email, credential.loginSecret)
            transport.sendMessage(message, message.allRecipients)
        } finally {
            runCatching { transport.close() }
        }
        return message
    }

    /**
     * Builds the MIME document without touching the network. Shared by 发送 and 保存草稿 so a
     * draft stored on the server looks exactly like the message it will become.
     */
    fun buildMessage(
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        subject: String,
        textBody: String,
        htmlBody: String?,
        attachments: List<File>,
        /** Drafts may legitimately have no recipient yet; a send never may. */
        requireRecipients: Boolean = true
    ): MimeMessage {
        if (requireRecipients && to.isEmpty() && cc.isEmpty() && bcc.isEmpty()) {
            throw IllegalArgumentException("缺少收件人")
        }
        return MimeMessage(session()).apply {
            setFrom(InternetAddress(email))
            setRecipients(Message.RecipientType.TO, to.toAddressArray())
            if (cc.isNotEmpty()) setRecipients(Message.RecipientType.CC, cc.toAddressArray())
            if (bcc.isNotEmpty()) setRecipients(Message.RecipientType.BCC, bcc.toAddressArray())
            setSubject(subject, "UTF-8")
            setSentDate(Date())

            val alternative = MimeMultipart("alternative")
            alternative.addBodyPart(MimeBodyPart().apply { setText(textBody, "UTF-8") })
            if (!htmlBody.isNullOrBlank()) {
                alternative.addBodyPart(MimeBodyPart().apply {
                    setContent(htmlBody, "text/html; charset=UTF-8")
                })
            }

            if (attachments.isEmpty()) {
                setContent(alternative)
            } else {
                val mixed = MimeMultipart("mixed")
                mixed.addBodyPart(MimeBodyPart().apply { setContent(alternative) })
                attachments.forEach { file ->
                    mixed.addBodyPart(MimeBodyPart().apply {
                        val bytes = file.readBytes()
                        val shownName = file.prettyName()
                        dataHandler = DataHandler(ByteArrayDataSource(bytes, guessMime(shownName)))
                        fileName = shownName
                    })
                }
                setContent(mixed)
            }
            saveChanges()
        }
    }

    /** Best-effort copy into the Sent folder; failure is logged, never surfaced as a send error. */
    fun appendToSent(message: MimeMessage, folderPath: String) {
        runCatching {
            val store = session().getStore("imap")
            store.connect(cfg.imapHost, cfg.imapPort, email, credential.loginSecret)
            try {
                val folder = store.getFolder(folderPath)
                if (!folder.exists()) folder.create(javax.mail.Folder.HOLDS_MESSAGES)
                folder.open(javax.mail.Folder.READ_WRITE)
                folder.appendMessages(arrayOf<Message>(message))
                folder.close(false)
            } finally {
                runCatching { store.close() }
            }
        }.onFailure { DiagLog.w("Smtp", "append to sent failed", it) }
    }

    private fun List<String>.toAddressArray(): Array<InternetAddress> =
        map { InternetAddress(it.trim()) }.toTypedArray()

    private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "pdf" -> "application/pdf"
        "txt", "md" -> "text/plain"
        "csv" -> "text/csv"
        "html" -> "text/html"
        "zip" -> "application/zip"
        "doc" -> "application/msword"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xls" -> "application/vnd.ms-excel"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "ppt" -> "application/vnd.ms-powerpoint"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        else -> "application/octet-stream"
    }
}
