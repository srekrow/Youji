package com.mailhub.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.mailhub.app.data.entity.GroupAccountCrossRef
import com.mailhub.app.data.entity.GroupEntity
import com.mailhub.app.data.entity.GroupWithCount
import kotlinx.coroutines.flow.Flow

@Dao
interface GroupDao {

    @Query(
        """
        SELECT g.id AS id, g.name AS name, g.colorSeed AS colorSeed, g.sortOrder AS sortOrder,
               (SELECT COUNT(*) FROM group_accounts ga WHERE ga.groupId = g.id) AS accountCount
        FROM groups g
        ORDER BY g.sortOrder ASC, g.createdAt ASC
        """
    )
    fun observeGroups(): Flow<List<GroupWithCount>>

    @Query("SELECT * FROM groups ORDER BY sortOrder ASC, createdAt ASC")
    suspend fun getAll(): List<GroupEntity>

    @Query("SELECT * FROM groups WHERE id = :id")
    suspend fun getById(id: String): GroupEntity?

    @Upsert
    suspend fun upsert(group: GroupEntity)

    @Query("DELETE FROM groups WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT accountId FROM group_accounts WHERE groupId = :groupId")
    suspend fun getAccountIds(groupId: String): List<String>

    @Query("SELECT accountId, groupId FROM group_accounts")
    suspend fun getAllLinks(): List<GroupAccountCrossRef>

    @Query("DELETE FROM group_accounts WHERE groupId = :groupId")
    suspend fun clearMembers(groupId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMembers(refs: List<GroupAccountCrossRef>)

    @Query("DELETE FROM group_accounts WHERE accountId = :accountId")
    suspend fun removeAccountEverywhere(accountId: String)

    @Query("SELECT COUNT(*) FROM group_accounts WHERE groupId = :groupId")
    suspend fun memberCount(groupId: String): Int
}
