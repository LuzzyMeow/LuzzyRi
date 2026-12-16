package me.rerere.rikkahub.ui.pages.knowledge

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import me.rerere.ai.provider.ProviderManager
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.knowledge.KnowledgeEmbeddingResolver
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallTester
import me.rerere.rikkahub.data.repository.KnowledgeRepository
import org.koin.compose.koinInject

/**
 * 知识库 UI 的依赖装配。
 *
 * `KnowledgeRepository` / `KnowledgeEmbeddingResolver` / `KnowledgeRecallTester` 目前没有
 * 在 `di/` 里注册（那几个文件不在本任务的允许修改范围内），而 `AppDatabase`、`SettingsStore`、
 * `ProviderManager` 已经在 `dataSourceModule` 里是单例。所以这里用同一份 DAO 拼出这三个对象
 * 并 `remember` 住，保证一次组合里只有一个实例。
 *
 * 这是纯装配、不含业务逻辑：一旦 `di/` 被允许修改，把这三段搬进 Koin 即可，调用方无需改动。
 */
@Composable
fun rememberKnowledgeRepository(): KnowledgeRepository {
    val context = LocalContext.current
    val db = koinInject<AppDatabase>()
    return remember(context, db) {
        KnowledgeRepository(
            filesRoot = context.applicationContext.filesDir,
            groupDao = db.knowledgeBaseGroupDao(),
            baseDao = db.knowledgeBaseDao(),
            bindingDao = db.knowledgeBaseAssistantDao(),
            itemDao = db.knowledgeItemDao(),
            noteDao = db.knowledgeNoteDao(),
            urlSnapshotDao = db.knowledgeUrlSnapshotDao(),
            chunkDao = db.knowledgeChunkDao(),
            embeddingDao = db.knowledgeEmbeddingDao(),
            indexRunDao = db.knowledgeIndexRunDao(),
        )
    }
}

@Composable
fun rememberKnowledgeEmbeddingResolver(): KnowledgeEmbeddingResolver {
    val providerManager = koinInject<ProviderManager>()
    val settingsStore = koinInject<SettingsStore>()
    return remember(providerManager, settingsStore) {
        KnowledgeEmbeddingResolver(providerManager = providerManager, settingsStore = settingsStore)
    }
}

@Composable
fun rememberKnowledgeRecallTester(): KnowledgeRecallTester {
    val repository = rememberKnowledgeRepository()
    val resolver = rememberKnowledgeEmbeddingResolver()
    val db = koinInject<AppDatabase>()
    return remember(repository, resolver, db) {
        KnowledgeRecallTester(
            repository = repository,
            resolver = resolver,
            embeddingDao = db.knowledgeEmbeddingDao(),
            itemDao = db.knowledgeItemDao(),
        )
    }
}
