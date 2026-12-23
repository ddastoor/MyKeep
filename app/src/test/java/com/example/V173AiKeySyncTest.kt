package com.example

import android.app.KeyguardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AiAssistantController
import com.example.ai.AiAssistantScreen
import com.example.ai.AiHttp
import com.example.ai.AiKeyCipher
import com.example.ai.AiKeyStore
import com.example.ai.AiKeySyncCrypto
import com.example.ai.AiKeySyncEnvelope
import com.example.ai.AiKeySyncPayload
import com.example.ai.AiProvider
import com.example.ai.AiProviders
import com.example.ai.AiSetup
import com.example.ai.AiSyncActions
import com.example.ai.DeepInsightsActions
import com.example.ai.DeepInsightsSection
import com.example.ai.HttpReply
import com.example.ai.RepositoryAiPort
import com.example.ai.aiAuthenticateOverride
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteEntity
import com.example.data.local.NoteWithDetails
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.DriveFileItem
import com.example.data.remote.DriveFileListResponse
import com.example.data.remote.DriveSyncStatus
import com.example.data.remote.GoogleDriveApi
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.remote.GoogleUserInfoResponse
import com.example.data.repository.NotesRepository
import com.example.data.vault.Kdf
import com.example.ui.theme.MyKeepTheme
import com.example.visual.LayoutLint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import retrofit2.Response
import java.io.File
import java.util.UUID

/**
 * Exhaustive cross-platform crypto, Drive sync isolation, state machine, and small-phone 200%-font
 * Compose UI + LayoutLint tests for v1.73.0 Opt-In End-to-End Encrypted AI Key Sync.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w320dp-h568dp-mdpi")
class V173AiKeySyncTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private val originalHttp = AiProviders.http

    private class PlainTestCipher : AiKeyCipher {
        override fun encrypt(plain: ByteArray): Pair<ByteArray, ByteArray> = ByteArray(12) { 7 } to plain
        override fun decrypt(iv: ByteArray, data: ByteArray): ByteArray = data
        override fun reset() {}
    }

    /** Multi-file fake Drive appDataFolder supporting notes vault + `mykeep_ai_key.enc.json`. */
    private class MultiFileFakeDriveApi : GoogleDriveApi {
        val files = linkedMapOf<String, Pair<String, String>>() // id -> (name, content)
        var seq = 0
        var failAiKeyWithCode: Int? = null
        var deleteCalls = mutableListOf<String>()

        fun put(name: String, content: String): String {
            val existing = files.entries.firstOrNull { it.value.first == name }?.key
            val id = existing ?: "file_${++seq}"
            files[id] = name to content
            return id
        }

        fun contentByName(name: String): String? = files.values.firstOrNull { it.first == name }?.second

        override suspend fun getUserInfo(bearerToken: String): Response<GoogleUserInfoResponse> =
            Response.success(GoogleUserInfoResponse("tester@example.com"))

        override suspend fun listFiles(
            bearerToken: String,
            spaces: String,
            query: String,
            fields: String,
        ): Response<DriveFileListResponse> {
            val wanted = Regex("name = '([^']+)'").find(query)?.groupValues?.get(1)
            if (wanted == AiKeySyncCrypto.DRIVE_FILE_NAME && failAiKeyWithCode != null) {
                return Response.error(failAiKeyWithCode!!, "err".toResponseBody())
            }
            val matches = files.entries
                .filter { wanted == null || it.value.first == wanted }
                .map { DriveFileItem(id = it.key, name = it.value.first) }
            return Response.success(DriveFileListResponse(matches))
        }

        override suspend fun listFilesPage(
            bearerToken: String,
            query: String,
            pageToken: String?,
            spaces: String,
            fields: String,
            pageSize: Int,
        ): Response<DriveFileListResponse> = Response.success(DriveFileListResponse(emptyList()))

        override suspend fun downloadFile(
            bearerToken: String,
            fileId: String,
            alt: String,
        ): Response<ResponseBody> {
            val entry = files[fileId] ?: return Response.error(404, "missing".toResponseBody())
            if (entry.first == AiKeySyncCrypto.DRIVE_FILE_NAME && failAiKeyWithCode != null) {
                return Response.error(failAiKeyWithCode!!, "err".toResponseBody())
            }
            return Response.success(entry.second.toResponseBody("application/json".toMediaType()))
        }

        override suspend fun createMultipartFile(
            bearerToken: String,
            uploadType: String,
            metadata: MultipartBody.Part,
            media: MultipartBody.Part,
        ): Response<DriveFileItem> {
            val meta = Buffer().also { metadata.body.writeTo(it) }.readUtf8()
            val name = Regex("\"name\":\"([^\"]+)\"").find(meta)?.groupValues?.get(1) ?: "unknown"
            if (name == AiKeySyncCrypto.DRIVE_FILE_NAME && failAiKeyWithCode != null) {
                return Response.error(failAiKeyWithCode!!, "err".toResponseBody())
            }
            val body = Buffer().also { media.body.writeTo(it) }.readUtf8()
            val id = put(name, body)
            return Response.success(DriveFileItem(id = id, name = name))
        }

        override suspend fun updateFileMedia(
            bearerToken: String,
            fileId: String,
            uploadType: String,
            content: RequestBody,
        ): Response<DriveFileItem> {
            val entry = files[fileId] ?: return Response.error(404, "missing".toResponseBody())
            if (entry.first == AiKeySyncCrypto.DRIVE_FILE_NAME && failAiKeyWithCode != null) {
                return Response.error(failAiKeyWithCode!!, "err".toResponseBody())
            }
            val body = Buffer().also { content.writeTo(it) }.readUtf8()
            files[fileId] = entry.first to body
            return Response.success(DriveFileItem(id = fileId, name = entry.first))
        }

        override suspend fun deleteFile(
            bearerToken: String,
            fileId: String,
        ): Response<Unit> {
            val entry = files[fileId]
            if (entry?.first == AiKeySyncCrypto.DRIVE_FILE_NAME && failAiKeyWithCode != null) {
                return Response.error(failAiKeyWithCode!!, "err".toResponseBody())
            }
            deleteCalls += fileId
            files.remove(fileId)
            return Response.success(Unit)
        }
    }

    private fun freshKeyStore(): AiKeyStore {
        val prefs = context.getSharedPreferences("v173_ai_keys_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        return AiKeyStore(prefs, PlainTestCipher())
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        Shadows.shadowOf(km).setIsDeviceSecure(true)
        aiAuthenticateOverride = { _, _, onSuccess, _ -> onSuccess() }
    }

    @After
    fun tearDown() {
        aiAuthenticateOverride = null
        AiProviders.http = originalHttp
    }

    // ==================== 1. SHARED CROSS-PLATFORM CRYPTO VECTOR ====================

    @Test
    fun sharedVector_decryptsIdenticallyAndRejectsTamperingAndDowngrades() {
        val file = listOf("../testdata/ai-key-sync-vector.json", "testdata/ai-key-sync-vector.json")
            .map(::File)
            .firstOrNull { it.exists() }
            ?: error("testdata/ai-key-sync-vector.json not found from ${File(".").absolutePath}")
        val vec = JSONObject(file.readText(Charsets.UTF_8))
        val env = AiKeySyncEnvelope.fromJsonObject(vec.getJSONObject("envelope"))
        assertNotNull("Shared envelope must parse cleanly", env)
        env!!

        // 1. Valid passphrase opens exact payload fields
        val expected = vec.getJSONObject("expected")
        val opened = AiKeySyncCrypto.open(env, vec.getString("passphrase"))
        assertNotNull("Shared vector must decrypt on Android", opened)
        opened!!
        assertEquals(AiProvider.GEMINI, opened.provider)
        assertEquals(expected.getString("apiKey"), opened.apiKey)
        assertEquals(expected.getString("backupKey"), opened.backupKey)
        assertEquals(expected.getString("model"), opened.model)
        assertEquals("low", opened.efforts["gemini:gemini-2.5-flash"])
        assertEquals(expected.getString("serperKey"), opened.serperKey)
        assertEquals(expected.getLong("savedAt"), opened.savedAt)

        // Unknown provider string is strictly rejected (never coerced to GEMINI)
        assertNull(AiKeySyncEnvelope.fromJsonObject(env.toJsonObject().put("provider", "bogus")))

        // 2. Wrong passphrase fails
        assertNull(AiKeySyncCrypto.open(env, "wrong-passphrase-123"))
        assertNull(AiKeySyncCrypto.open(env, ""))

        // 3. Tampered ciphertext fails AES-GCM authentication
        val badChar = if (env.ciphertext.last() == 'A') 'B' else 'A'
        val tampered = env.copy(ciphertext = env.ciphertext.dropLast(1) + badChar)
        assertNull(AiKeySyncCrypto.open(tampered, vec.getString("passphrase")))

        // 4. Outer provider mismatch (claimed OpenAI while inner payload is Gemini) is rejected
        val mismatchedProvider = env.copy(provider = AiProvider.OPENAI)
        assertNull(AiKeySyncCrypto.open(mismatchedProvider, vec.getString("passphrase")))

        // 5. Non-Argon2id KDF and unsealed plaintext envelopes are rejected at parse & open
        val pbkdf2Json = env.toJsonObject().put("kdf", "pbkdf2\$100000\$AAAAAAAAAAAAAAAAAAAAAA==")
        assertNull(AiKeySyncEnvelope.fromJsonObject(pbkdf2Json))
        assertNull(AiKeySyncCrypto.open(env.copy(kdf = "pbkdf2\$100000\$AAAAAAAAAAAAAAAAAAAAAA=="), vec.getString("passphrase")))

        val unsealedJson = env.toJsonObject().put("ciphertext", """{"v":1,"provider":"gemini","apiKey":"plain"}""")
        assertNull(AiKeySyncEnvelope.fromJsonObject(unsealedJson))
        assertNull(AiKeySyncCrypto.open(env.copy(ciphertext = """{"v":1,"provider":"gemini","apiKey":"plain"}"""), vec.getString("passphrase")))
    }

    @Test
    fun sealAndOpen_roundTripsDefaultParamsAndEnforcesMinPassphraseLength() {
        val payload = AiKeySyncPayload(
            provider = AiProvider.ANTHROPIC,
            apiKey = "sk-ant-api03-roundtrip-secret-987654",
            backupKey = null,
            model = "claude-sonnet-4-5",
            efforts = mapOf("anthropic:claude-sonnet-4-5" to "medium"),
            serperKey = "serper-key-abc",
            savedAt = 1_760_000_000_000L,
        )
        // Short passphrase rejected (< 8 chars)
        val tooShort = runCatching { AiKeySyncCrypto.seal(payload, "1234567", "Pixel 9") }
        assertTrue(tooShort.isFailure)

        val env = AiKeySyncCrypto.seal(
            payload = payload,
            passphrase = "pässwörd-ünicode-2026!",
            updatedBy = "Pixel 9 Pro",
            params = Kdf.DEFAULT,
            updatedAt = 1_760_000_555_000L,
        )
        val rawJson = env.toJsonString()
        // Zero plaintext leakage anywhere in serialized envelope
        assertFalse(rawJson.contains(payload.apiKey))
        assertFalse(rawJson.contains("serper-key-abc"))
        assertFalse(rawJson.contains("pässwörd"))

        val parsed = AiKeySyncEnvelope.fromJsonString(rawJson)!!
        val opened = AiKeySyncCrypto.open(parsed, "pässwörd-ünicode-2026!")!!
        assertEquals(payload, opened)
    }

    // ==================== 2. AI KEY STORE STATE MACHINE & DRIVE SYNC ISOLATION ====================

    @Test
    fun driveSync_pushesPullsDeletesIsolatedFile_andNeverLeaksKeysIntoVaultBundle() = runBlocking {
        val fakeApi = MultiFileFakeDriveApi()
        val tempDir = File(context.cacheDir, "v173_sync_${UUID.randomUUID()}").apply { mkdirs() }
        val db1 = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java).allowMainThreadQueries().build()
        val db2 = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java).allowMainThreadQueries().build()
        try {
            val prefs1 = UserPreferencesRepository(
                PreferenceDataStoreFactory.create(scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
                    File(tempDir, "p1.preferences_pb")
                },
            )
            val prefs2 = UserPreferencesRepository(
                PreferenceDataStoreFactory.create(scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
                    File(tempDir, "p2.preferences_pb")
                },
            )
            val repo1 = NotesRepository(db1.dao())
            val repo2 = NotesRepository(db2.dao())
            repo1.createNote(title = "Trip", body = "Pack passport")

            // Device 1 configures AI key + backup + Serper key and stages encrypted sync upload
            val keys1 = freshKeyStore()
            assertTrue(keys1.save(AiProvider.GEMINI, "gemini-2.5-pro", "AIzaSyDeviceOneSecretKey12345"))
            assertTrue(keys1.saveBackup("AIzaSyDeviceOneBackupKey67890"))
            keys1.setEffort(AiProvider.GEMINI, "gemini-2.5-pro", "high")
            val env1 = AiKeySyncCrypto.seal(
                payload = keys1.buildSyncPayload(serperKey = "serper-live-secret-555")!!,
                passphrase = "shared-sync-pass-2026",
                updatedBy = "Linux Desktop",
                params = Kdf.Params(memoryKiB = 1024, iterations = 1, parallelism = 1),
                updatedAt = 2_000_000L,
            )
            keys1.stageSyncUpload(env1)

            val mgr1 = GoogleDriveSyncManager(repo1, prefs1, fakeApi, aiKeys = keys1)
            assertTrue(mgr1.syncWithGoogleDrive("tok-1") is DriveSyncStatus.Synced)

            // Assert Drive has BOTH files, and mykeep_vault.json contains ZERO AI key material!
            val vaultJson = fakeApi.contentByName("mykeep_vault.json")
            val aiKeyJson = fakeApi.contentByName(AiKeySyncCrypto.DRIVE_FILE_NAME)
            assertNotNull(vaultJson)
            assertNotNull(aiKeyJson)
            assertFalse("Vault bundle must never contain API key", vaultJson!!.contains("AIzaSyDeviceOne"))
            assertFalse("Vault bundle must never contain Serper key", vaultJson.contains("serper-live-secret"))
            assertFalse("Encrypted AI file must never contain plaintext API key", aiKeyJson!!.contains("AIzaSyDeviceOne"))
            assertFalse("Encrypted AI file must never contain plaintext Serper key", aiKeyJson.contains("serper-live-secret"))
            assertNull("Pending upload cleared after Drive push", keys1.state.value.pendingSyncUpload)
            assertEquals(2_000_000L, keys1.state.value.lastKeySyncedAt)

            // Device 2 (fresh phone) syncs -> discovers encrypted AI key without auto-decrypting
            val keys2 = freshKeyStore()
            assertFalse(keys2.state.value.configured)
            assertFalse(keys2.state.value.hasImportableRemote)
            val mgr2 = GoogleDriveSyncManager(repo2, prefs2, fakeApi, aiKeys = keys2)
            assertTrue(mgr2.syncWithGoogleDrive("tok-2") is DriveSyncStatus.Synced)

            assertFalse(keys2.state.value.configured)
            assertTrue("Fresh device must detect importable remote AI key", keys2.state.value.hasImportableRemote)
            val pulledEnv = keys2.state.value.remoteSyncEnvelope!!
            val decrypted = AiKeySyncCrypto.open(pulledEnv, "shared-sync-pass-2026")!!
            assertTrue(keys2.importFromSyncPayload(decrypted, pulledEnv))
            assertTrue(keys2.state.value.configured)
            assertTrue(keys2.state.value.unlocked)
            assertFalse(keys2.state.value.hasImportableRemote)
            assertFalse(keys2.state.value.hasNewerRemote)
            assertEquals("AIzaSyDeviceOneSecretKey12345", keys2.config()!!.apiKey)
            assertEquals("AIzaSyDeviceOneBackupKey67890", keys2.config()!!.backupKey)
            assertEquals("serper-live-secret-555", decrypted.serperKey)

            // Device 1 pushes a newer update -> Device 2 detects hasNewerRemote & dismiss works until even newer
            val envUpdate = AiKeySyncCrypto.seal(
                payload = decrypted.copy(apiKey = "AIzaSyRotatedNewKey99999"),
                passphrase = "shared-sync-pass-2026",
                updatedBy = "Linux Desktop",
                params = Kdf.Params(memoryKiB = 1024, iterations = 1, parallelism = 1),
                updatedAt = 3_000_000L,
            )
            fakeApi.put(AiKeySyncCrypto.DRIVE_FILE_NAME, envUpdate.toJsonString())
            assertTrue(mgr2.syncWithGoogleDrive() is DriveSyncStatus.Synced)
            assertTrue(keys2.state.value.hasNewerRemote)
            // Local key was NOT silently overwritten!
            assertEquals("AIzaSyDeviceOneSecretKey12345", keys2.config()!!.apiKey)
            keys2.dismissRemoteEnvelope(3_000_000L)
            assertFalse(keys2.state.value.hasNewerRemote)

            // Failure isolation: Drive HTTP 500 on AI key file must NOT break notes sync
            fakeApi.failAiKeyWithCode = 500
            assertTrue(mgr2.syncWithGoogleDrive() is DriveSyncStatus.Synced)
            fakeApi.failAiKeyWithCode = null

            // Deleting remote AI key from Drive removes file and resets sync flags
            keys1.stageRemoteDelete()
            assertTrue(mgr1.syncAiKeyFile())
            assertNull(fakeApi.contentByName(AiKeySyncCrypto.DRIVE_FILE_NAME))
            assertFalse(keys1.state.value.syncEnabled)
            assertFalse(keys1.state.value.pendingRemoteDelete)
            assertTrue(fakeApi.deleteCalls.isNotEmpty())
        } finally {
            db1.close()
            db2.close()
        }
    }

    // ==================== 3. COMPOSE UI + 320dp @ 200% FONT LAYOUT LINT ====================

    @Test
    fun ui_deepInsightsInlineSyncUnlock_importsKeyAndPassesLayoutLintAt200Percent() {
        val keys = freshKeyStore()
        val env = AiKeySyncCrypto.seal(
            payload = AiKeySyncPayload(
                provider = AiProvider.GEMINI,
                apiKey = "AIzaSySyncedInlineKey123456",
                model = "gemini-flash-latest",
                serperKey = "serper-inline-777",
                savedAt = 1_760_000_000_000L,
            ),
            passphrase = "unlock-inline-2026",
            updatedBy = "Windows Chrome",
            params = Kdf.Params(memoryKiB = 1024, iterations = 1, parallelism = 1),
            updatedAt = 1_760_000_123_000L,
        )
        keys.setRemoteSyncEnvelope(env)

        var appliedSerper: String? = null
        val note = NoteWithDetails(
            note = NoteEntity(id = "n1", title = "Asian Store", body = "Check opening hours"),
            tags = emptyList(),
            checklistItems = emptyList(),
            attachments = emptyList(),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
                MyKeepTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        DeepInsightsSection(
                            keys = keys,
                            details = note,
                            allNotes = listOf(note),
                            noteTagPaths = emptyList(),
                            allTagPaths = emptyList(),
                            actions = DeepInsightsActions(
                                onOpenNote = {},
                                onLinkNote = {},
                                onAddTag = {},
                                onSetReminder = {},
                                onAddTodos = {},
                                onNewChecklist = {},
                            ),
                            onSetupAiKey = {},
                            syncActions = AiSyncActions(onApplySerperKey = { appliedSerper = it }),
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("deep_insights_sync_unlock").assertIsDisplayed()
        composeRule.onNodeWithTag("deep_insights_setup").assertDoesNotExist()
        val violations = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertEquals("LayoutLint violations:\n${violations.joinToString("\n")}", emptyList<LayoutLint.Violation>(), violations)

        // Wrong passphrase keeps card visible and unconfigured
        composeRule.onNodeWithTag("deep_insights_sync_password").performScrollTo().performTextInput("wrong-pass")
        composeRule.onNodeWithTag("deep_insights_sync_submit").performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("deep_insights_sync_unlock").fetchSemanticsNodes().size == 1 && !keys.state.value.configured
        }
        assertFalse(keys.state.value.configured)

        // Enter right passphrase -> imports key, applies Serper key, and flips directly to deep_insights_run
        composeRule.onNodeWithTag("deep_insights_sync_password").performScrollTo().performTextReplacement("unlock-inline-2026")
        composeRule.onNodeWithTag("deep_insights_sync_submit").performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            keys.state.value.configured &&
                keys.state.value.unlocked &&
                composeRule.onAllNodesWithTag("deep_insights_run").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("AIzaSySyncedInlineKey123456", keys.config()!!.apiKey)
        assertEquals("serper-inline-777", appliedSerper)
        composeRule.onNodeWithTag("deep_insights_sync_unlock").assertDoesNotExist()
        composeRule.onNodeWithTag("deep_insights_run").assertIsDisplayed()
    }

    @Test
    fun ui_aiSetupOptInAndImport_andSettingsDeleteScope_passLayoutLintAt200Percent() {
        AiProviders.http = AiHttp { _, _, _, _ ->
            HttpReply(
                200,
                JSONObject().put("models", JSONArray().put(JSONObject().put("name", "models/gemini-flash-latest"))).toString(),
            )
        }
        val keys = freshKeyStore()
        val env = AiKeySyncCrypto.seal(
            payload = AiKeySyncPayload(
                provider = AiProvider.GEMINI,
                apiKey = "AIzaSyRemotePhoneKey99999",
                model = "gemini-flash-latest",
                serperKey = "serper-phone-888",
                savedAt = 1_760_000_000_000L,
            ),
            passphrase = "phone-sync-pass-2026",
            updatedBy = "Linux Chrome",
            params = Kdf.Params(memoryKiB = 1024, iterations = 1, parallelism = 1),
            updatedAt = 1_760_000_500_000L,
        )
        keys.setRemoteSyncEnvelope(env)

        var appliedSerper: String? = null
        var deletedRemoteCount = 0
        val db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java).allowMainThreadQueries().build()
        try {
            val port = RepositoryAiPort(NotesRepository(db.dao()), scheduleReminder = { _, _ -> })
            val controller = AiAssistantController(keys, port, CoroutineScope(SupervisorJob() + Dispatchers.Main)) {}

            composeRule.setContent {
                CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
                    MyKeepTheme {
                        AiAssistantScreen(
                            keys = keys,
                            controller = controller,
                            notes = emptyList(),
                            onBack = {},
                            onOpenNote = {},
                            onMessage = {},
                            syncActions = AiSyncActions(
                                onPushSyncedKey = { true to "Synced" },
                                onDeleteRemoteKey = {
                                    deletedRemoteCount++
                                    keys.markRemoteDeleted()
                                    true to "Removed from Drive"
                                },
                                onApplySerperKey = { appliedSerper = it },
                            ),
                        )
                    }
                }
            }

            // 1. Setup screen shows import card + opt-in checkbox
            composeRule.onNodeWithTag("ai_sync_import").assertIsDisplayed()
            composeRule.onNodeWithTag("ai_sync_optin").performScrollTo().assertIsDisplayed()
            val setupViolations = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
            assertEquals("LayoutLint violations:\n${setupViolations.joinToString("\n")}", emptyList<LayoutLint.Violation>(), setupViolations)

            // Toggling opt-in reveals passphrase fields & enforces >= 8 chars
            composeRule.onNodeWithTag("ai_sync_optin").performScrollTo().performClick()
            composeRule.onNodeWithTag("ai_sync_new_passphrase").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("ai_save").performScrollTo().assertIsNotEnabled()

            // 2. Unlock & import the remote key -> switches to chat, applies Serper key
            composeRule.onNodeWithTag("ai_sync_import_password").performScrollTo().performTextInput("phone-sync-pass-2026")
            composeRule.onNodeWithTag("ai_sync_import_submit").performScrollTo().performClick()
            composeRule.waitUntil(5_000) { keys.state.value.configured && keys.state.value.unlocked }
            assertEquals("AIzaSyRemotePhoneKey99999", keys.config()!!.apiKey)
            assertEquals("serper-phone-888", appliedSerper)

            // 3. Inject a newer remote envelope -> update banner appears in AiAssistantScreen
            val newerEnv = AiKeySyncCrypto.seal(
                payload = AiKeySyncPayload(AiProvider.GEMINI, "AIzaSyNewerRemoteKey11111"),
                passphrase = "phone-sync-pass-2026",
                updatedBy = "Windows Desktop",
                params = Kdf.Params(memoryKiB = 1024, iterations = 1, parallelism = 1),
                updatedAt = 1_760_000_999_000L,
            )
            keys.setRemoteSyncEnvelope(newerEnv)
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag("ai_sync_update_banner").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("ai_sync_update_banner").assertIsDisplayed()
            composeRule.onNodeWithTag("ai_sync_update_dismiss").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag("ai_sync_update_banner").fetchSemanticsNodes().isEmpty()
            }

            // 4. Open AI settings -> verify Encrypted AI key sync section + Delete scope dialog defaults to phone only
            composeRule.onNodeWithTag("ai_settings").performClick()
            composeRule.onNodeWithTag("ai_sync_settings").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("ai_sync_push").performScrollTo().assertIsEnabled()
            composeRule.onNodeWithTag("ai_delete_key").performScrollTo().performClick()
            composeRule.onNodeWithTag("ai_delete_dialog").assertIsDisplayed()
            composeRule.onNodeWithTag("ai_delete_local_only").assertIsDisplayed()
            composeRule.onNodeWithTag("ai_delete_include_drive").assertIsDisplayed()
            // Confirm default ("This phone only") -> does NOT delete remote Drive copy!
            composeRule.onNodeWithTag("ai_delete_confirm").performClick()
            composeRule.waitUntil(5_000) { !keys.state.value.configured }
            assertEquals(0, deletedRemoteCount)
            assertNotNull("Remote envelope kept when deleting on phone only", keys.state.value.remoteSyncEnvelope)
        } finally {
            db.close()
        }
    }
}
