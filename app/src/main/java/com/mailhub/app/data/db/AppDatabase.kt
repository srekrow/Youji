package com.mailhub.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mailhub.app.data.dao.AccountDao
import com.mailhub.app.data.dao.AttachmentDao
import com.mailhub.app.data.dao.ContactDao
import com.mailhub.app.data.dao.FolderDao
import com.mailhub.app.data.dao.GroupDao
import com.mailhub.app.data.dao.MessageDao
import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.data.entity.AttachmentEntity
import com.mailhub.app.data.entity.ContactEntity
import com.mailhub.app.data.entity.FolderEntity
import com.mailhub.app.data.entity.GroupAccountCrossRef
import com.mailhub.app.data.entity.GroupEntity
import com.mailhub.app.data.entity.MessageEntity

@Database(
    entities = [
        AccountEntity::class,
        FolderEntity::class,
        MessageEntity::class,
        AttachmentEntity::class,
        GroupEntity::class,
        GroupAccountCrossRef::class,
        ContactEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun accountDao(): AccountDao
    abstract fun folderDao(): FolderDao
    abstract fun messageDao(): MessageDao
    abstract fun attachmentDao(): AttachmentDao
    abstract fun groupDao(): GroupDao
    abstract fun contactDao(): ContactDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        /**
         * v2 adds the body-cache bookkeeping columns. Existing rows keep their local state —
         * a destructive fallback would throw away every synced mailbox on upgrade.
         *
         * The same migration repairs Outlook.com accounts created by v1, which pointed IMAP at
         * the legacy `imap-mail.outlook.com` host that does not speak OAuth2/XOAUTH2.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN bodyCachedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE messages ADD COLUMN lastAccessAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    UPDATE accounts
                    SET imapHost = 'outlook.office365.com'
                    WHERE authKind = 'OAUTH2_DEVICE_CODE'
                      AND lower(imapHost) IN ('imap-mail.outlook.com', 'imap.outlook.com')
                    """.trimIndent()
                )
            }
        }

        /**
         * v3 repairs folder roles that the old path-substring matcher got wrong: every folder
         * below the inbox (`INBOX/项目A`, `INBOX.Sent`) matched "inbox" and was promoted to the
         * INBOX role, which made the folder list show a dozen "收件箱" and pulled unrelated mail
         * into the aggregated inbox. Leaf-name matching cannot be expressed in SQL, so the
         * offending rows are reset to OTHER here; the next sync recomputes every role from
         * LIST + SPECIAL-USE.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    UPDATE folders SET role = 'OTHER'
                    WHERE lower(path) LIKE 'inbox/%' OR lower(path) LIKE 'inbox.%'
                    """.trimIndent()
                )
            }
        }

        /**
         * v4 adds the local address book. Purely additive: no existing table is touched, so an
         * upgrade keeps every synced mailbox. The SQL mirrors exactly what Room generates for
         * [ContactEntity] — a mismatch here would make Room fall back to a destructive rebuild.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `contacts` (
                        `id` TEXT NOT NULL,
                        `name` TEXT,
                        `email` TEXT NOT NULL,
                        `emailLower` TEXT NOT NULL,
                        `useCount` INTEGER NOT NULL,
                        `lastUsedAt` INTEGER NOT NULL,
                        `source` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_contacts_emailLower` ON `contacts` (`emailLower`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_contacts_lastUsedAt` ON `contacts` (`lastUsedAt`)"
                )
            }
        }

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "mailhub.db"
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .fallbackToDestructiveMigration()
                .build()
                .also { instance = it }
        }
    }
}
