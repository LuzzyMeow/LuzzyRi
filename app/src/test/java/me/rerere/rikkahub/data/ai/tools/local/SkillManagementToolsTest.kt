package me.rerere.rikkahub.data.ai.tools.local

import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.skills.SkillArchiveRecord
import me.rerere.rikkahub.data.skills.SkillArchiveStore
import me.rerere.rikkahub.data.skills.SkillDocumentEditor
import me.rerere.rikkahub.data.skills.SkillDocumentValidator
import me.rerere.rikkahub.data.skills.SkillHistoryStore
import me.rerere.rikkahub.data.skills.SkillMetadata
import me.rerere.rikkahub.data.skills.SkillPackageFiles
import me.rerere.rikkahub.data.skills.SkillPackageSaveResult
import me.rerere.rikkahub.data.skills.SkillRevisionRecord
import me.rerere.rikkahub.data.skills.sha256Hex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.uuid.Uuid

class SkillManagementToolsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `skill_delete archives attachments and returns an importable recoverable snapshot`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("delete"))
        val binary = byteArrayOf(1, 2, 3, -4, 127)
        fixture.backend.install(
            "alpha",
            mapOf(
                "SKILL.md" to skillMarkdown("alpha", "v1", "first").toByteArray(),
                "assets/data.bin" to binary,
                "notes.txt" to "attached".toByteArray(),
            ),
        )
        fixture.bind("alpha")

        val result = fixture.invoke(
            "skill_delete",
            buildJsonObject { put("name", "alpha") },
        )

        assertTrue(result.boolean("ok"))
        assertTrue(result.boolean("deleted"))
        assertTrue(result.boolean("recoverable"))
        val archiveId = result.string("archive_id")
        assertNotNull(archiveId)
        assertNotNull(fixture.backend.archiveStore.readFiles(archiveId!!))
        assertFalse(File(fixture.backend.skillsRoot, "alpha").exists())
        assertTrue("alpha" !in fixture.store.settings.assistants.single().enabledSkills)

        val snapshot = result["snapshot"]!!.jsonObject
        assertEquals("alpha", snapshot["name"]!!.jsonPrimitive.content)
        assertTrue(snapshot.containsKey("skill_md"))
        val attachment = snapshot["files"]!!.jsonArray.first {
            it.jsonObject["path"]!!.jsonPrimitive.content == "assets/data.bin"
        }.jsonObject
        assertEquals("base64", attachment["encoding"]!!.jsonPrimitive.content)
        assertTrue(attachment.containsKey("content"))

        val restored = fixture.invoke(
            "skill_restore_archive",
            buildJsonObject { put("archive_id", archiveId) },
        )
        assertTrue(restored.boolean("ok"))
        assertTrue(restored.boolean("restored"))
        assertTrue(restored.boolean("bound"))
        val restoredSkill = fixture.backend.findSkill("alpha")
        assertNotNull(restoredSkill)
        assertArrayEquals(binary, fixture.backend.readFiles(restoredSkill!!)["assets/data.bin"])
        assertTrue("alpha" in fixture.store.settings.assistants.single().enabledSkills)
    }

    @Test
    fun `shared skills reject delete and archive without mutating active package`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("shared"))
        fixture.backend.install(
            "shared",
            mapOf("SKILL.md" to skillMarkdown("shared", "v1", "shared").toByteArray()),
        )
        fixture.bind("shared")
        val otherId = Uuid.random()
        fixture.store.settings = fixture.store.settings.copy(
            assistants = fixture.store.settings.assistants + Assistant(
                id = otherId,
                name = "Other",
                boundSkills = setOf("shared"),
                enabledSkills = setOf("shared"),
            ),
        )

        val delete = fixture.invoke(
            "skill_delete",
            buildJsonObject { put("name", "shared") },
        )
        assertFalse(delete.boolean("ok"))
        assertEquals("resource_in_use", delete.string("code"))
        assertTrue(delete["referenced_by"]!!.jsonArray.any {
            it.jsonObject["assistant_id"]!!.jsonPrimitive.content == otherId.toString()
        })
        assertNotNull(fixture.backend.findSkill("shared"))
        assertTrue(fixture.backend.archiveStore.list().isEmpty())

        val archive = fixture.invoke(
            "skill_archive",
            buildJsonObject {
                put("name", "shared")
                put("reason", "test")
            },
        )
        assertFalse(archive.boolean("ok"))
        assertEquals("resource_in_use", archive.string("code"))
        assertNotNull(fixture.backend.findSkill("shared"))
        assertTrue(fixture.backend.archiveStore.list().isEmpty())
        assertTrue("shared" in fixture.store.settings.assistants.first { it.id == otherId }.enabledSkills)
    }

    @Test
    fun `skill_update checks expected revision and rolls back files when settings sync fails`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("update"))
        val original = fixture.backend.install(
            "alpha",
            mapOf("SKILL.md" to skillMarkdown("alpha", "v1", "old").toByteArray()),
        )
        fixture.bind("alpha")
        val revision = original.revision

        val wrongRevision = fixture.invoke(
            "skill_update",
            buildJsonObject {
                put("name", "alpha")
                put("expected_revision", "not-the-current-revision")
                put("body", "should not write")
            },
        )
        assertFalse(wrongRevision.boolean("ok"))
        assertEquals("conflict", wrongRevision.string("code"))
        assertEquals("v1", fixture.backend.readFiles(fixture.backend.findSkill("alpha")!!).getValue("SKILL.md").toString(Charsets.UTF_8).substringAfter("version: ").substringBefore('\n'))

        fixture.store.failNextUpdate = true
        val failed = fixture.invoke(
            "skill_update",
            buildJsonObject {
                put("name", "alpha")
                put("new_name", "beta")
                put("description", "new description")
                put("body", "new body")
                put("expected_revision", revision)
            },
        )
        assertFalse(failed.boolean("ok"))
        assertEquals("operation_failed", failed.string("code"))
        assertNotNull(fixture.backend.findSkill("alpha"))
        assertNull(fixture.backend.findSkill("beta"))
        val afterRollback = fixture.backend.readFiles(fixture.backend.findSkill("alpha")!!)
            .getValue("SKILL.md").toString(Charsets.UTF_8)
        assertTrue(afterRollback.contains("name: alpha"))
        assertTrue(afterRollback.contains("v1"))
        assertTrue("alpha" in fixture.store.settings.assistants.single().enabledSkills)

        val saved = fixture.invoke(
            "skill_update",
            buildJsonObject {
                put("name", "alpha")
                put("expected_revision", revision)
                put("description", "updated")
                put("body", "updated body")
            },
        )
        assertTrue(saved.boolean("ok"))
        assertTrue(saved.boolean("updated"))
        assertTrue(saved["changed_fields"]!!.jsonArray.any { it.jsonPrimitive.content == "description" })
        assertNotNull(saved["before"])
        assertNotNull(saved["after"])
        assertTrue(
            fixture.backend.readFiles(fixture.backend.findSkill("alpha")!!)
                .getValue("SKILL.md").toString(Charsets.UTF_8)
                .contains("updated"),
        )

        val saveConflict = fixture.invoke(
            "skill_save",
            buildJsonObject {
                put("name", "alpha")
                put("content", skillMarkdown("alpha", "v3", "save"))
                put("expected_revision", revision)
            },
        )
        assertFalse(saveConflict.boolean("ok"))
        assertEquals("conflict", saveConflict.string("code"))
    }

    @Test
    fun `skill_list and skill_get calculate shared deletable and referenced_by from actual bindings`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("inventory"))
        fixture.backend.install(
            "alpha",
            mapOf("SKILL.md" to skillMarkdown("alpha", "v1", "desc").toByteArray()),
        )
        fixture.bind("alpha")
        val otherId = Uuid.random()
        fixture.store.settings = fixture.store.settings.copy(
            assistants = fixture.store.settings.assistants + Assistant(
                id = otherId,
                name = "Other",
                boundSkills = setOf("alpha"),
                enabledSkills = setOf("alpha"),
            ),
        )

        val listed = fixture.invoke("skill_list", buildJsonObject {})
        val inventory = listed["skills"]!!.jsonArray.single().jsonObject
        assertTrue(inventory.boolean("shared"))
        assertFalse(inventory.boolean("deletable"))
        assertTrue(inventory["referenced_by"]!!.jsonArray.any {
            it.jsonObject["assistant_id"]!!.jsonPrimitive.content == otherId.toString()
        })

        val detail = fixture.invoke(
            "skill_get",
            buildJsonObject { put("name", "alpha") },
        )["skill"]!!.jsonObject
        assertTrue(detail.boolean("shared"))
        assertFalse(detail.boolean("deletable"))
        assertTrue(detail["referenced_by"]!!.jsonArray.any {
            it.jsonObject["assistant_id"]!!.jsonPrimitive.content == otherId.toString()
        })

        fixture.store.settings = fixture.store.settings.copy(
            assistants = fixture.store.settings.assistants.filterNot { it.id == otherId },
        )
        val solo = fixture.invoke("skill_list", buildJsonObject {})["skills"]!!.jsonArray.single().jsonObject
        assertFalse(solo.boolean("shared"))
        assertTrue(solo.boolean("deletable"))
        assertTrue(solo["referenced_by"]!!.jsonArray.isEmpty())
    }

    @Test
    fun `skill_create dry run matches name rule and skill_import rejects duplicate attachment paths`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("create-import"))
        val mismatch = fixture.invoke(
            "skill_create",
            buildJsonObject {
                put("name", "target")
                put("content", skillMarkdown("other", "v1", "desc"))
                put("dry_run", true)
            },
        )
        assertTrue(mismatch.boolean("ok"))
        assertFalse(mismatch.boolean("valid"))
        assertFalse(mismatch.boolean("would_create"))
        assertFalse(mismatch.boolean("name_matches_target"))

        val mismatchActual = fixture.invoke(
            "skill_create",
            buildJsonObject {
                put("name", "target")
                put("content", skillMarkdown("other", "v1", "desc"))
            },
        )
        assertFalse(mismatchActual.boolean("ok"))
        assertEquals("validation_failed", mismatchActual.string("code"))
        assertNull(fixture.backend.findSkill("target"))

        val duplicateImport = fixture.invoke(
            "skill_import",
            buildJsonObject {
                put(
                    "package",
                    buildJsonObject {
                        put("skill_md", skillMarkdown("dup", "v1", "desc"))
                        put(
                            "files",
                            JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("path", "a.txt")
                                        put("content", "one")
                                    },
                                    buildJsonObject {
                                        put("path", "./a.txt")
                                        put("content", "two")
                                    },
                                ),
                            ),
                        )
                    },
                )
            },
        )
        assertFalse(duplicateImport.boolean("ok"))
        assertEquals("invalid_argument", duplicateImport.string("code"))
        assertEquals("package.files[1].path", duplicateImport.string("field"))
        assertNull(fixture.backend.findSkill("dup"))
    }

    @Test
    fun `skill_import overwrite with bind false reports actual binding and snapshots`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("import-bind"))
        fixture.backend.install(
            "alpha",
            mapOf("SKILL.md" to skillMarkdown("alpha", "v1", "before").toByteArray()),
        )
        fixture.bind("alpha")

        val result = fixture.invoke(
            "skill_import",
            buildJsonObject {
                put(
                    "package",
                    buildJsonObject {
                        put("skill_md", skillMarkdown("alpha", "v2", "after"))
                        put(
                            "files",
                            JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("path", "attachment.txt")
                                        put("encoding", "utf8")
                                        put("content", "new attachment")
                                    },
                                ),
                            ),
                        )
                    },
                )
                put("overwrite", true)
                put("bind", false)
            },
        )

        assertTrue(result.boolean("ok"))
        assertTrue(result.boolean("imported"))
        assertTrue(result.boolean("overwrote"))
        assertFalse(result.boolean("requested_bind"))
        assertTrue(result.boolean("bound"))
        assertTrue(result["skill"]!!.jsonObject.boolean("bound"))
        assertTrue("alpha" in fixture.store.settings.assistants.single().enabledSkills)
        assertTrue(result["changed_fields"]!!.jsonArray.any { it.jsonPrimitive.content == "content" })
        assertTrue(result["changed_fields"]!!.jsonArray.any { it.jsonPrimitive.content == "files" })
        assertNotNull(result["before"])
        assertNotNull(result["after"])
        assertNotNull(fixture.backend.readFiles(fixture.backend.findSkill("alpha")!!)["attachment.txt"])
    }

    @Test
    fun `skill_restore preserves attachments and renamed identity from moved history`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("restore"))
        val binary = byteArrayOf(9, 8, 7, -1)
        fixture.backend.install(
            "alpha",
            mapOf(
                "SKILL.md" to skillMarkdown("alpha", "v1", "old").toByteArray(),
                "assets/old.bin" to binary,
            ),
        )
        fixture.bind("alpha")

        val secondVersion = fixture.invoke(
            "skill_update",
            buildJsonObject {
                put("name", "alpha")
                put("content", skillMarkdown("alpha", "v2", "second"))
            },
        )
        assertTrue(secondVersion.boolean("ok"))

        val renamed = fixture.invoke(
            "skill_update",
            buildJsonObject {
                put("name", "alpha")
                put("new_name", "beta")
                put("body", "renamed body")
            },
        )
        assertTrue(renamed.boolean("ok"))
        assertTrue(renamed.boolean("renamed"))
        assertNull(fixture.backend.findSkill("alpha"))
        assertNotNull(fixture.backend.findSkill("beta"))
        assertTrue(fixture.backend.listHistory("alpha", 20).isEmpty())
        val historyAfterRename = fixture.backend.listHistory("beta", 20)
        assertTrue(historyAfterRename.any { it.version == "v1" })
        assertTrue(historyAfterRename.any { it.version == "v2" })

        val imported = fixture.invoke(
            "skill_import",
            buildJsonObject {
                put(
                    "package",
                    buildJsonObject {
                        put("skill_md", skillMarkdown("beta", "v4", "fourth"))
                        put(
                            "files",
                            JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("path", "assets/new.bin")
                                        put("encoding", "base64")
                                        put("content", "AQID")
                                    },
                                ),
                            ),
                        )
                    },
                )
                put("overwrite", true)
            },
        )
        assertTrue(imported.boolean("ok"))
        assertNull(fixture.backend.findSkill("beta")!!.let { fixture.backend.readFiles(it)["assets/old.bin"] })
        val v1Revision = fixture.backend.listHistory("beta", 20).first { it.version == "v1" }

        val restored = fixture.invoke(
            "skill_restore",
            buildJsonObject {
                put("name", "beta")
                put("revision", v1Revision.revision)
            },
        )
        assertTrue(restored.boolean("ok"))
        assertTrue(restored.boolean("restored"))
        assertTrue(restored["changed_fields"]!!.jsonArray.any { it.jsonPrimitive.content == "files" })
        assertFalse(restored.boolean("renamed"))
        val restoredFiles = fixture.backend.readFiles(fixture.backend.findSkill("beta")!!)
        assertArrayEquals(binary, restoredFiles["assets/old.bin"])
        assertNull(restoredFiles["assets/new.bin"])
        val restoredMd = restoredFiles.getValue("SKILL.md").toString(Charsets.UTF_8)
        assertTrue(restoredMd.contains("name: beta"))
        assertTrue(restoredMd.contains("old"))
        assertTrue(restoredMd.contains("v1"))
    }

    @Test
    fun `concurrent skill_update with the same expected revision has one conflict`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("concurrent"))
        val original = fixture.backend.install(
            "race",
            mapOf("SKILL.md" to skillMarkdown("race", "v1", "old").toByteArray()),
        )
        fixture.bind("race")

        val responses = listOf("one", "two").map { value ->
            async {
                fixture.invoke(
                    "skill_update",
                    buildJsonObject {
                        put("name", "race")
                        put("expected_revision", original.revision)
                        put("body", value)
                    },
                )
            }
        }.awaitAll()
        assertEquals(1, responses.count { it.boolean("ok") })
        assertEquals(1, responses.count { !it.boolean("ok") && it.string("code") == "conflict" })
        val saved = fixture.backend.readFiles(fixture.backend.findSkill("race")!!)
            .getValue("SKILL.md").toString(Charsets.UTF_8)
        assertTrue(saved.contains("one") || saved.contains("two"))
    }

    @Test
    fun `skill_set_enabled binds unbound skill and unbind is idempotent`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("bind-unbound"))
        fixture.backend.install(
            "unbound",
            mapOf("SKILL.md" to skillMarkdown("unbound", "v1", "desc").toByteArray()),
        )

        val bind = fixture.invoke(
            "skill_set_enabled",
            buildJsonObject {
                put("name", "unbound")
                put("enabled", true)
            },
        )
        assertTrue(bind.boolean("ok"))
        assertTrue(bind.boolean("changed"))
        assertTrue(bind.boolean("bound"))
        val boundOwner = fixture.store.settings.assistants.single()
        assertTrue("unbound" in boundOwner.boundSkills)
        assertTrue("unbound" in boundOwner.enabledSkills)

        val unbind = fixture.invoke(
            "skill_unbind",
            buildJsonObject { put("name", "unbound") },
        )
        assertTrue(unbind.boolean("ok"))
        assertTrue(unbind.boolean("unbound"))
        val unboundOwner = fixture.store.settings.assistants.single()
        assertFalse("unbound" in unboundOwner.boundSkills)
        assertFalse("unbound" in unboundOwner.enabledSkills)

        val again = fixture.invoke(
            "skill_set_enabled",
            buildJsonObject {
                put("name", "unbound")
                put("enabled", false)
            },
        )
        assertTrue(again.boolean("ok"))
        assertFalse(again.boolean("changed"))
        assertFalse(again.boolean("bound"))
    }

    @Test
    fun `bound but disabled skill stays listed and can be enabled or unbound`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("bound-disabled"))
        fixture.backend.install(
            "paused",
            mapOf("SKILL.md" to skillMarkdown("paused", "v1", "desc").toByteArray()),
        )
        fixture.store.settings = fixture.store.settings.copy(
            assistants = fixture.store.settings.assistants.map {
                if (it.id == fixture.ownerId) {
                    it.copy(boundSkills = setOf("paused"), enabledSkills = emptySet())
                } else {
                    it
                }
            },
        )

        val listed = fixture.invoke("skill_list", buildJsonObject {})
        val inventory = listed["skills"]!!.jsonArray.single().jsonObject
        assertTrue(inventory.boolean("bound"))
        assertFalse(inventory.boolean("enabled"))

        val enabled = fixture.invoke(
            "skill_set_enabled",
            buildJsonObject {
                put("name", "paused")
                put("enabled", true)
            },
        )
        assertTrue(enabled.boolean("changed"))
        assertTrue(enabled.boolean("bound"))
        assertTrue(enabled.boolean("enabled"))
        assertTrue("paused" in fixture.store.settings.assistants.single().enabledSkills)

        val unbound = fixture.invoke(
            "skill_unbind",
            buildJsonObject { put("name", "paused") },
        )
        assertTrue(unbound.boolean("unbound"))
        val owner = fixture.store.settings.assistants.single()
        assertFalse("paused" in owner.boundSkills)
        assertFalse("paused" in owner.enabledSkills)
    }

    @Test
    fun `skill_files_apply rejects conflict and applies changes with history snapshot`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("files-apply"))
        val initial = skillMarkdown("files", "v1", "desc")
        fixture.backend.install(
            "files",
            mapOf(
                "SKILL.md" to initial.toByteArray(),
                "notes.txt" to "old".toByteArray(),
            ),
        )
        fixture.bind("files")
        val revision = fixture.backend.findSkill("files")!!.revision
        val changes = JsonArray(
            listOf(
                buildJsonObject {
                    put("path", "notes.txt")
                    put("content", "new")
                },
                buildJsonObject {
                    put("path", "extra/data.txt")
                    put("content", "eA==")
                    put("encoding", "base64")
                },
            )
        )

        val preview = fixture.invoke(
            "skill_files_apply",
            buildJsonObject {
                put("name", "files")
                put("changes", changes)
                put("expected_revision", revision)
                put("dry_run", true)
            },
        )
        assertTrue(preview.toString(), preview.boolean("ok"))
        assertTrue(preview.boolean("would_apply"))
        assertEquals(
            "old",
            fixture.backend.readFiles(fixture.backend.findSkill("files")!!)["notes.txt"]!!
                .toString(Charsets.UTF_8),
        )

        val applied = fixture.invoke(
            "skill_files_apply",
            buildJsonObject {
                put("name", "files")
                put("changes", changes)
                put("expected_revision", revision)
            },
        )
        assertTrue(applied.toString(), applied.boolean("ok"))
        assertTrue(applied.boolean("applied"))
        val saved = fixture.backend.readFiles(fixture.backend.findSkill("files")!!)
        assertEquals("new", saved["notes.txt"]!!.toString(Charsets.UTF_8))
        assertEquals("x", saved["extra/data.txt"]!!.toString(Charsets.UTF_8))
        assertTrue(saved.containsKey("extra/data.txt"))
        assertNotNull(applied.string("saved_revision"))
        assertEquals(1, fixture.backend.listHistory("files", 20).size)

        val conflict = fixture.invoke(
            "skill_files_apply",
            buildJsonObject {
                put("name", "files")
                put("changes", changes)
                put("expected_revision", revision)
            },
        )
        assertFalse(conflict.boolean("ok"))
        assertEquals("conflict", conflict.string("code"))
    }

    @Test
    fun `skill_file_list paginates and skill_validate luzzy profile marks python not run`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("file-tools"))
        fixture.backend.install(
            "file-skill",
            mapOf(
                "SKILL.md" to skillMarkdown("file-skill", "v1", "desc").toByteArray(),
                "a.txt" to "a".toByteArray(),
                "b.bin" to byteArrayOf(0, 1, 2),
            ),
        )
        fixture.bind("file-skill")

        val list = fixture.invoke(
            "skill_file_list",
            buildJsonObject {
                put("name", "file-skill")
                put("offset", 1)
                put("limit", 1)
            },
        )
        assertTrue(list.boolean("ok"))
        assertEquals(3, list["file_count"]!!.jsonPrimitive.content.toInt())
        assertEquals(1, list["files"]!!.jsonArray.size)
        assertTrue(list.boolean("has_more"))

        val read = fixture.invoke(
            "skill_file_read",
            buildJsonObject {
                put("name", "file-skill")
                put("path", "b.bin")
            },
        )
        assertTrue(read.boolean("ok"))
        assertEquals("base64", read.string("encoding"))

        val validation = fixture.invoke(
            "skill_validate",
            buildJsonObject {
                put("profile", "luzzy-distill")
                put(
                    "content",
                    "---\nname: luzzy-sample\ndescription: desc\nmetadata:\n  version: \"1.0.0\"\n---\n" +
                        "## 前置条件\n\n```sh\npython scripts/doctor.py\n```\n",
                )
            },
        )
        assertTrue(validation.toString(), validation.boolean("ok"))
        assertTrue(validation.boolean("valid"))
        assertEquals("luzzy-distill", validation.string("profile"))
        assertFalse(validation.boolean("python_scripts_run"))
        assertEquals("NOT_RUN", validation.string("python_scripts_status"))
    }

    @Test
    fun `skill_import_local imports a package with overrides and binds to the owner`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("import-local"))
        fixture.backend.localPackages["github.zip"] = ExternalSkillPackage(
            files = mapOf(
                "SKILL.md" to skillMarkdown("local-skill", "1.0.0", "from local zip").toByteArray(),
                "references/guide.md" to "guide".toByteArray(),
            ),
            sourceLabel = "github.zip",
        )

        val dryRun = fixture.invoke(
            "skill_import_local",
            buildJsonObject {
                put("path", "github.zip")
                put("category", "工具")
                put("tags", JsonArray(listOf(JsonPrimitive("导入"), JsonPrimitive("本地"))))
                put("dry_run", true)
            },
        )
        assertTrue(dryRun.toString(), dryRun.boolean("ok"))
        assertTrue(dryRun.boolean("dry_run"))
        assertFalse(dryRun.boolean("imported"))
        assertEquals("local", dryRun.string("source_kind"))
        assertEquals("github.zip", dryRun.string("source"))
        assertTrue(dryRun["files"]!!.jsonArray.map { it.jsonPrimitive.content }.contains("references/guide.md"))

        val imported = fixture.invoke(
            "skill_import_local",
            buildJsonObject {
                put("path", "github.zip")
                put("category", "工具")
                put("tags", JsonArray(listOf(JsonPrimitive("导入"), JsonPrimitive("本地"))))
                put("bind", true)
            },
        )
        assertTrue(imported.toString(), imported.boolean("ok"))
        assertTrue(imported.boolean("imported"))
        assertTrue(imported.boolean("bound"))
        assertEquals("local", imported.string("source_kind"))
        val skill = fixture.backend.findSkill("local-skill")
        assertNotNull(skill)
        assertEquals("工具", skill!!.category)
        assertEquals(listOf("导入", "本地"), skill.tags)
        assertArrayEquals("guide".toByteArray(), fixture.backend.readFiles(skill)["references/guide.md"])
        assertTrue("local-skill" in fixture.store.settings.assistants.single().boundSkills)
    }

    @Test
    fun `skill_import_github forwards branch and entry path and imports package`() = runBlocking {
        val fixture = Fixture(tempFolder.newFolder("import-github"))
        val url = "https://github.com/owner/repo/tree/main/skills/demo"
        fixture.backend.githubPackages[url] = ExternalSkillPackage(
            files = mapOf(
                "SKILL.md" to skillMarkdown("github-skill", "2.0.0", "from github").toByteArray(),
                "notes.txt" to "note".toByteArray(),
            ),
            sourceLabel = url,
        )

        val imported = fixture.invoke(
            "skill_import_github",
            buildJsonObject {
                put("url", url)
                put("branch", "main")
                put("entry_path", "skills/demo")
            },
        )

        assertTrue(imported.toString(), imported.boolean("ok"))
        assertTrue(imported.boolean("imported"))
        assertEquals("github", imported.string("source_kind"))
        assertEquals("skills/demo", fixture.backend.lastGithubEntryPath)
        assertEquals("main", fixture.backend.lastGithubBranch)
        val skill = fixture.backend.findSkill("github-skill")
        assertNotNull(skill)
        assertEquals("note", fixture.backend.readFiles(skill!!)["notes.txt"]?.toString(Charsets.UTF_8))
        assertTrue("github-skill" in fixture.store.settings.assistants.single().boundSkills)
    }

    private class Fixture(root: File) {
        val backend = FakeSkillBackend(root)
        val ownerId: Uuid = Uuid.random()
        val store = MemorySkillStore(
            ownerId = ownerId,
            settings = Settings(
                assistants = listOf(Assistant(id = ownerId, name = "Owner")),
            ),
        )
        val tools: List<Tool> = skillTools(store, backend)

        fun bind(name: String) {
            store.settings = store.settings.copy(
                assistants = store.settings.assistants.map {
                    if (it.id == ownerId) {
                        it.copy(
                            boundSkills = it.boundSkills + name,
                            enabledSkills = it.enabledSkills + name,
                        )
                    } else {
                        it
                    }
                },
            )
        }

        suspend fun invoke(name: String, args: JsonObject): JsonObject =
            invokeTool(tools, name, args)
    }

    private fun skillMarkdown(name: String, version: String, description: String): String =
        "---\nname: $name\ndescription: $description\nversion: $version\n---\n\nbody"
}

private class MemorySkillStore(
    override val ownerId: Uuid,
    var settings: Settings,
) : SelfResourceStore {
    var failNextUpdate = false

    override suspend fun readSettings(): Settings = settings

    override suspend fun update(transform: (Settings, Assistant) -> Settings): Settings {
        if (failNextUpdate) {
            failNextUpdate = false
            error("settings update failed")
        }
        val owner = settings.assistants.first { it.id == ownerId }
        settings = transform(settings, owner)
        return settings
    }
}

private class FakeSkillBackend(root: File) : SkillToolBackend {
    val skillsRoot: File = File(root, "skills").apply { mkdirs() }
    val archiveStore = SkillArchiveStore(File(root, "archives"))
    private val historyStore = SkillHistoryStore(File(root, "history"))
    private val metadata = linkedMapOf<String, SkillMetadata>()
    val localPackages = mutableMapOf<String, ExternalSkillPackage>()
    val githubPackages = mutableMapOf<String, ExternalSkillPackage>()
    var lastGithubBranch: String? = null
    var lastGithubEntryPath: String? = null

    override suspend fun loadLocalSkillPackage(path: String, entryPath: String?): ExternalSkillPackage =
        localPackages[path] ?: error("missing local package: $path")

    override suspend fun loadGitHubSkillPackage(
        url: String,
        branch: String?,
        entryPath: String?,
    ): ExternalSkillPackage {
        lastGithubBranch = branch
        lastGithubEntryPath = entryPath
        return githubPackages[url] ?: error("missing github package: $url")
    }

    fun install(name: String, files: Map<String, ByteArray>): SkillMetadata {
        val dir = File(skillsRoot, name)
        dir.mkdirs()
        files.forEach { (path, bytes) ->
            val target = File(dir, path)
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
        }
        val skill = metadataFor(name, dir, files)
        metadata[name] = skill
        return skill
    }

    override fun listInstalled(): List<SkillMetadata> = metadata.values.toList()

    override fun findSkill(name: String): SkillMetadata? = metadata[name]

    override fun userDirectoryExists(name: String): Boolean =
        runCatching { File(skillsRoot, name).exists() }.getOrDefault(false)

    override fun readFiles(skill: SkillMetadata): Map<String, ByteArray> =
        runCatching { SkillPackageFiles.collect(skill.skillDir) }.getOrDefault(emptyMap())

    override fun savePackage(
        targetName: String,
        files: Map<String, ByteArray>,
        replacing: SkillMetadata?,
        reason: String,
        recordHistory: Boolean,
    ): SkillPackageSaveResult? {
        val normalized = SkillPackageFiles.normalizeAndValidate(files)
        val content = normalized.getValue("SKILL.md").toString(Charsets.UTF_8)
        val validation = SkillDocumentValidator.inspect(content)
        if (!validation.valid || validation.name != targetName) return null
        val targetDir = File(skillsRoot, targetName)
        if (replacing == null && targetDir.exists()) return null
        if (replacing != null && replacing.builtin) return null
        if (replacing == null) {
            historyStore.clear(targetName)
        }
        val oldFiles = replacing?.let { readFiles(it) }.orEmpty()
        val beforeRevision = if (recordHistory && replacing != null) {
            historyStore.record(replacing, oldFiles, reason)
        } else {
            null
        }
        val previousDir = replacing?.skillDir
        if (previousDir != null && previousDir != targetDir && previousDir.exists()) {
            previousDir.deleteRecursively()
        }
        targetDir.deleteRecursively()
        targetDir.mkdirs()
        normalized.forEach { (path, bytes) ->
            val target = File(targetDir, path)
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
        }
        if (replacing != null) metadata.remove(replacing.name)
        if (replacing != null && replacing.name != targetName) {
            historyStore.move(replacing.name, targetName)
        }
        val saved = metadataFor(targetName, targetDir, normalized)
        metadata[targetName] = saved
        return SkillPackageSaveResult(
            skill = saved,
            beforeRevision = beforeRevision,
            changedFiles = normalized.keys.filter { path ->
                oldFiles[path]?.contentEquals(normalized[path]) != true
            }.sorted(),
        )
    }

    override suspend fun deleteSkill(skill: SkillMetadata): Boolean {
        if (skill.builtin) return false
        val dir = skill.skillDir
        if (!dir.exists() || !dir.deleteRecursively()) return false
        metadata.remove(skill.name)
        historyStore.clear(skill.name)
        return true
    }

    override fun listHistory(name: String, limit: Int): List<SkillRevisionRecord> =
        historyStore.list(name, limit)

    override fun readRevision(name: String, revision: String): Map<String, ByteArray>? =
        historyStore.readPackage(name, revision)

    override fun restoreRevision(
        skill: SkillMetadata,
        revision: String,
        reason: String,
    ): SkillPackageSaveResult? {
        val archived = historyStore.readPackage(skill.name, revision) ?: return null
        val skillMd = archived["SKILL.md"]?.toString(Charsets.UTF_8) ?: return null
        val validation = SkillDocumentValidator.inspect(skillMd)
        val restoredMd = if (validation.name != skill.name && validation.frontmatter.isNotEmpty()) {
            SkillDocumentEditor.patch(skillMd, name = skill.name)
        } else {
            skillMd
        }
        return savePackage(
            targetName = skill.name,
            files = archived.toMutableMap().apply { put("SKILL.md", restoredMd.toByteArray()) },
            replacing = skill,
            reason = reason,
            recordHistory = true,
        )
    }

    override fun archivePackage(
        skill: SkillMetadata,
        reason: String,
        boundAssistantIds: List<String>,
    ): SkillArchiveRecord? {
        val record = createArchivePackage(skill, reason, boundAssistantIds) ?: return null
        if (!skill.skillDir.deleteRecursively()) {
            archiveStore.delete(record.id)
            return null
        }
        metadata.remove(skill.name)
        historyStore.clear(skill.name)
        return record
    }

    override fun createArchivePackage(
        skill: SkillMetadata,
        reason: String,
        boundAssistantIds: List<String>,
    ): SkillArchiveRecord? =
        archiveStore.archive(skill, readFiles(skill), reason, boundAssistantIds)

    override fun discardArchive(archiveId: String): Boolean = archiveStore.delete(archiveId)

    override fun listArchives(): List<SkillArchiveRecord> = archiveStore.list()

    override fun readArchiveFiles(archiveId: String): Map<String, ByteArray>? =
        archiveStore.readFiles(archiveId)

    private fun metadataFor(
        name: String,
        dir: File,
        files: Map<String, ByteArray>,
    ): SkillMetadata {
        val content = files.getValue("SKILL.md").toString(Charsets.UTF_8)
        val validation = SkillDocumentValidator.inspect(content)
        return SkillMetadata(
            name = name,
            description = validation.description.orEmpty(),
            skillDir = dir,
            version = validation.version,
            license = validation.license,
            compatibility = validation.compatibility,
            category = validation.category,
            tags = validation.tags,
            metadata = validation.metadata,
            frontmatter = validation.frontmatter,
            updatedAt = System.currentTimeMillis(),
            revision = SkillPackageFiles.packageDigest(files).take(12),
            packageDigest = SkillPackageFiles.packageDigest(files),
            fileCount = files.size,
            totalBytes = files.values.sumOf { it.size.toLong() },
        )
    }
}

private suspend fun invokeTool(
    tools: List<Tool>,
    name: String,
    args: JsonObject,
): JsonObject {
    val tool = tools.first { it.name == name }
    val text = (tool.execute(args).single() as UIMessagePart.Text).text
    return Json.parseToJsonElement(text).jsonObject
}

private fun JsonObject.boolean(key: String): Boolean = getValue(key).jsonPrimitive.boolean

private fun JsonObject.string(key: String): String? =
    get(key)?.jsonPrimitive?.contentOrNull
