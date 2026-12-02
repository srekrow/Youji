package com.mailhub.app.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A user-defined group ("工作", "客户", "个人"). Groups are many-to-many with accounts and
 * power the aggregated group views.
 */
@Entity(tableName = "groups")
data class GroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val colorSeed: Int,
    val sortOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "group_accounts",
    primaryKeys = ["groupId", "accountId"],
    indices = [Index("accountId")]
)
data class GroupAccountCrossRef(
    val groupId: String,
    val accountId: String
)

data class GroupWithCount(
    val id: String,
    val name: String,
    val colorSeed: Int,
    val sortOrder: Int,
    val accountCount: Int
)
