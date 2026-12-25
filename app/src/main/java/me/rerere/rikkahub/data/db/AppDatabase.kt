package me.rerere.rikkahub.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import me.rerere.ai.core.TokenUsage
import me.rerere.rikkahub.data.db.dao.ConversationDAO
import me.rerere.rikkahub.data.db.dao.FavoriteDAO
import me.rerere.rikkahub.data.db.dao.FolderDAO
import me.rerere.rikkahub.data.db.dao.GenMediaDAO
import me.rerere.rikkahub.data.db.dao.ImportBatchDAO
import me.rerere.rikkahub.data.db.dao.KnowledgeBaseAssistantDao
import me.rerere.rikkahub.data.db.dao.KnowledgeBaseDao
import me.rerere.rikkahub.data.db.dao.KnowledgeBaseGroupDao
import me.rerere.rikkahub.data.db.dao.KnowledgeChunkDao
import me.rerere.rikkahub.data.db.dao.KnowledgeEmbeddingDao
import me.rerere.rikkahub.data.db.dao.KnowledgeIndexRunDao
import me.rerere.rikkahub.data.db.dao.KnowledgeItemDao
import me.rerere.rikkahub.data.db.dao.KnowledgeNoteDao
import me.rerere.rikkahub.data.db.dao.KnowledgeUrlSnapshotDao
import me.rerere.rikkahub.data.db.dao.ManagedFileDAO
import me.rerere.rikkahub.data.db.dao.MediaCreationDAO
import me.rerere.rikkahub.data.db.dao.MemoryConsolidationDAO
import me.rerere.rikkahub.data.db.dao.MemoryDAO
import me.rerere.rikkahub.data.db.dao.MemoryEmbeddingDAO
import me.rerere.rikkahub.data.db.dao.MemoryFactSourceDAO
import me.rerere.rikkahub.data.db.dao.MessageNodeDAO
import me.rerere.rikkahub.data.db.dao.RpMemoryDAO
import me.rerere.rikkahub.data.db.dao.TranslationHistoryDAO
import me.rerere.rikkahub.data.db.dao.UsageRecordDAO
import me.rerere.rikkahub.data.db.dao.WorkspaceDAO
import me.rerere.rikkahub.data.db.entity.ConversationEntity
import me.rerere.rikkahub.data.db.entity.FavoriteEntity
import me.rerere.rikkahub.data.db.entity.FolderEntity
import me.rerere.rikkahub.data.db.entity.GenMediaEntity
import me.rerere.rikkahub.data.db.entity.ImportBatchEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseAssistantEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseGroupEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeChunkEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeEmbeddingEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeNoteEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeUrlSnapshotEntity
import me.rerere.rikkahub.data.db.entity.ManagedFileEntity
import me.rerere.rikkahub.data.db.entity.MediaCreationNodeEntity
import me.rerere.rikkahub.data.db.entity.MediaCreationRecordEntity
import me.rerere.rikkahub.data.db.entity.MediaCreationSessionEntity
import me.rerere.rikkahub.data.db.entity.MemoryConsolidationEntity
import me.rerere.rikkahub.data.db.entity.MemoryEmbeddingEntity
import me.rerere.rikkahub.data.db.entity.MemoryFactSourceEntity
import me.rerere.rikkahub.data.db.entity.MemoryFileEntity
import me.rerere.rikkahub.data.db.entity.MessageNodeEntity
import me.rerere.rikkahub.data.db.entity.RpMemoryEntity
import me.rerere.rikkahub.data.db.entity.TranslationHistoryEntity
import me.rerere.rikkahub.data.db.entity.UsageRecordEntity
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.db.entity.TrpgAssetEntity
import me.rerere.rikkahub.data.db.entity.TrpgAssetRefEntity
import me.rerere.rikkahub.data.db.entity.TrpgCommitEntity
import me.rerere.rikkahub.data.db.entity.TrpgDraftEntity
import me.rerere.rikkahub.data.db.entity.TrpgGrowthSyncReceiptEntity
import me.rerere.rikkahub.data.db.entity.TrpgMemoryEntity
import me.rerere.rikkahub.data.db.entity.TrpgPcEntity
import me.rerere.rikkahub.data.db.entity.TrpgPcLedgerEntity
import me.rerere.rikkahub.data.db.entity.TrpgPcRevisionEntity
import me.rerere.rikkahub.data.db.entity.TrpgProviderAttemptEntity
import me.rerere.rikkahub.data.db.entity.TrpgRewardIdentityEntity
import me.rerere.rikkahub.data.db.entity.TrpgSaveEntity
import me.rerere.rikkahub.data.db.entity.TrpgStateSnapshotEntity
import me.rerere.rikkahub.data.db.entity.TrpgStoryCardEntity
import me.rerere.rikkahub.data.db.entity.TrpgStoryRevisionEntity
import me.rerere.rikkahub.data.db.entity.TrpgToolExecutionEntity
import me.rerere.rikkahub.data.db.entity.TrpgTurnEntity
import me.rerere.rikkahub.data.db.entity.TrpgTurnStepEntity
import me.rerere.rikkahub.data.db.dao.TrpgStorageDao
import me.rerere.rikkahub.data.subagents.SubAgentMessageEntity
import me.rerere.rikkahub.data.subagents.SubAgentRunEntity
import me.rerere.rikkahub.data.subagents.SubAgentTaskEntity
import me.rerere.rikkahub.data.subagents.SubAgentTeamEntity
import me.rerere.rikkahub.data.subagents.SubAgentMessageDao
import me.rerere.rikkahub.data.subagents.SubAgentRunDao
import me.rerere.rikkahub.data.subagents.SubAgentTaskDao
import me.rerere.rikkahub.data.subagents.SubAgentTeamDao
import me.rerere.rikkahub.data.groups.GroupChatRunEntity
import me.rerere.rikkahub.data.groups.GroupChatRunDao
import me.rerere.rikkahub.data.db.migrations.Migration_16_17
import me.rerere.rikkahub.data.db.migrations.Migration_22_23
import me.rerere.rikkahub.data.db.migrations.Migration_28_29
import me.rerere.rikkahub.data.db.migrations.Migration_8_9
import me.rerere.rikkahub.data.db.migrations.Migration_45_46
import me.rerere.rikkahub.utils.JsonInstant

@Database(
    entities = [
        ConversationEntity::class,
        MemoryFileEntity::class,
        MemoryConsolidationEntity::class,
        MemoryEmbeddingEntity::class,
        MemoryFactSourceEntity::class,
        RpMemoryEntity::class,
        GenMediaEntity::class,
        MessageNodeEntity::class,
        ManagedFileEntity::class,
        FavoriteEntity::class,
        WorkspaceEntity::class,
        FolderEntity::class,
        MediaCreationSessionEntity::class,
        MediaCreationNodeEntity::class,
        MediaCreationRecordEntity::class,
        TranslationHistoryEntity::class,
        UsageRecordEntity::class,
        ImportBatchEntity::class,
        KnowledgeBaseGroupEntity::class,
        KnowledgeBaseEntity::class,
        KnowledgeBaseAssistantEntity::class,
        KnowledgeItemEntity::class,
        KnowledgeNoteEntity::class,
        KnowledgeUrlSnapshotEntity::class,
        KnowledgeChunkEntity::class,
        KnowledgeEmbeddingEntity::class,
        KnowledgeIndexRunEntity::class,
        SubAgentTeamEntity::class,
        SubAgentRunEntity::class,
        SubAgentMessageEntity::class,
        SubAgentTaskEntity::class,
        GroupChatRunEntity::class,
        TrpgSaveEntity::class,
        TrpgDraftEntity::class,
        TrpgTurnEntity::class,
        TrpgTurnStepEntity::class,
        TrpgToolExecutionEntity::class,
        TrpgProviderAttemptEntity::class,
        TrpgCommitEntity::class,
        TrpgStateSnapshotEntity::class,
        TrpgStoryCardEntity::class,
        TrpgStoryRevisionEntity::class,
        TrpgPcEntity::class,
        TrpgPcRevisionEntity::class,
        TrpgPcLedgerEntity::class,
        TrpgRewardIdentityEntity::class,
        TrpgMemoryEntity::class,
        TrpgAssetEntity::class,
        TrpgAssetRefEntity::class,
        TrpgGrowthSyncReceiptEntity::class,
    ],
    version = 51,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9, spec = Migration_8_9::class),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 16, to = 17, spec = Migration_16_17::class),
        AutoMigration(from = 17, to = 18),
        AutoMigration(from = 18, to = 19),
        AutoMigration(from = 19, to = 20),
        AutoMigration(from = 20, to = 21),
        AutoMigration(from = 21, to = 22),
        AutoMigration(from = 22, to = 23, spec = Migration_22_23::class),
        AutoMigration(from = 23, to = 24),
        AutoMigration(from = 24, to = 25),
        AutoMigration(from = 25, to = 26),
        AutoMigration(from = 26, to = 27),
        AutoMigration(from = 28, to = 29, spec = Migration_28_29::class),
        AutoMigration(from = 29, to = 30),
        AutoMigration(from = 31, to = 32),
        AutoMigration(from = 33, to = 34),
        AutoMigration(from = 34, to = 35),
        AutoMigration(from = 35, to = 36),
        AutoMigration(from = 36, to = 37),
        AutoMigration(from = 37, to = 38),
        AutoMigration(from = 38, to = 39),
        AutoMigration(from = 39, to = 40),
        // 40 → 41 见 AppDatabaseFactory.addMigrations：手写迁移（只换索引），
        // 因为 AutoMigration 会整表重建 knowledge_chunk，DROP TABLE 会级联删掉全部 knowledge_embedding。
        // 41 → 42 同样是手写迁移（knowledge_base 删两列）：AutoMigration 会整表重建 knowledge_base，
        // DROP TABLE 会级联删掉 knowledge_item / knowledge_chunk / knowledge_embedding。
    ]
)
@TypeConverters(TokenUsageConverter::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun trpgStorageDao(): TrpgStorageDao
    abstract fun conversationDao(): ConversationDAO

    abstract fun memoryDao(): MemoryDAO

    abstract fun memoryConsolidationDao(): MemoryConsolidationDAO

    abstract fun memoryEmbeddingDao(): MemoryEmbeddingDAO

    abstract fun memoryFactSourceDao(): MemoryFactSourceDAO

    abstract fun rpMemoryDao(): RpMemoryDAO

    abstract fun genMediaDao(): GenMediaDAO

    abstract fun messageNodeDao(): MessageNodeDAO

    abstract fun managedFileDao(): ManagedFileDAO

    abstract fun favoriteDao(): FavoriteDAO

    abstract fun workspaceDao(): WorkspaceDAO

    abstract fun folderDao(): FolderDAO

    abstract fun mediaCreationDao(): MediaCreationDAO

    abstract fun translationHistoryDao(): TranslationHistoryDAO

    abstract fun knowledgeBaseGroupDao(): KnowledgeBaseGroupDao

    abstract fun knowledgeBaseDao(): KnowledgeBaseDao

    abstract fun knowledgeBaseAssistantDao(): KnowledgeBaseAssistantDao

    abstract fun knowledgeItemDao(): KnowledgeItemDao

    abstract fun knowledgeNoteDao(): KnowledgeNoteDao

    abstract fun knowledgeUrlSnapshotDao(): KnowledgeUrlSnapshotDao

    abstract fun knowledgeChunkDao(): KnowledgeChunkDao

    abstract fun knowledgeEmbeddingDao(): KnowledgeEmbeddingDao

    abstract fun knowledgeIndexRunDao(): KnowledgeIndexRunDao

    abstract fun usageRecordDao(): UsageRecordDAO

    abstract fun importBatchDao(): ImportBatchDAO

    abstract fun subAgentTeamDao(): SubAgentTeamDao
    abstract fun subAgentRunDao(): SubAgentRunDao
    abstract fun subAgentMessageDao(): SubAgentMessageDao
    abstract fun subAgentTaskDao(): SubAgentTaskDao
    abstract fun groupChatRunDao(): GroupChatRunDao
}

object TokenUsageConverter {
    @TypeConverter
    fun fromTokenUsage(usage: TokenUsage?): String {
        return JsonInstant.encodeToString(usage)
    }

    @TypeConverter
    fun toTokenUsage(usage: String): TokenUsage? {
        return JsonInstant.decodeFromString(usage)
    }
}
