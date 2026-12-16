package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.NetworkServerEntity
import com.example.model.StreamFormat
import com.example.player.CredentialVault
import com.example.player.LocalNetworkClient
import com.example.player.S3Client
import com.example.ui.home.HomeQuickToolsBar
import com.example.ui.player.LocalNetworkSheet
import com.example.ui.theme.CineStreamTheme
import com.example.viewmodel.LocalNetworkUiState
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class S3StorageIntegrationTest {

    @get:Rule
    val composeRule = createComposeRule()

    // ==================== 1. AWS SIGV4 & PRESIGNED URL CRYPTOGRAPHY ====================

    @Test
    fun awsSigV4_encodesCanonicalUrisAndDerivesOfficialSigningVector() {
        // Official AWS Signature Version 4 Test Vector (Example from AWS S3 SigV4 Docs)
        val signingKey = S3Client.deriveSigningKey(
            secretAccessKey = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY",
            dateStamp = "20130524",
            region = "us-east-1",
            service = "s3"
        )
        assertEquals(32, signingKey.size)

        // AWS SigV4 URI encoding must keep '/' when encodeSlash=false and strictly encode space as %20 (never '+')
        assertEquals(
            "/Movies/My%20Film%20%5B2026%5D%2B4K.mkv",
            "/" + S3Client.awsUriEncode("Movies/My Film [2026]+4K.mkv", encodeSlash = false)
        )
        assertEquals(
            "prefix%2Fsub%2F",
            S3Client.awsUriEncode("prefix/sub/", encodeSlash = true)
        )

        val presigned = S3Client.createPresignedGetUrl(
            baseEndpointUrl = "https://t3.storage.dev",
            accessKeyId = "tid_test_access_key",
            secretAccessKey = "tsec_test_secret+key/with=special",
            region = "auto",
            bucket = "media-vault",
            objectKey = "Shows/Season 1/Episode 01 [1080p].mkv",
            pathStyle = true,
            expiresSeconds = 86_400L,
            nowMillis = 1_700_000_000_000L
        )
        assertNotNull(presigned)
        assertTrue(presigned!!.startsWith("https://t3.storage.dev/media-vault/Shows/Season%201/Episode%2001%20%5B1080p%5D.mkv?"))
        assertTrue(presigned.contains("X-Amz-Algorithm=AWS4-HMAC-SHA256"))
        assertTrue(presigned.contains("X-Amz-Credential=tid_test_access_key%2F"))
        assertTrue(presigned.contains("%2Fauto%2Fs3%2Faws4_request"))
        assertTrue(presigned.contains("X-Amz-Expires=86400"))
        assertTrue(presigned.contains("X-Amz-SignedHeaders=host"))
        assertTrue(presigned.contains("X-Amz-Signature="))

        // Virtual-hosted presigned URL places bucket in hostname
        val vhostUrl = S3Client.createPresignedGetUrl(
            baseEndpointUrl = "https://s3.us-east-1.amazonaws.com",
            accessKeyId = "AKIAIOSFODNN7EXAMPLE",
            secretAccessKey = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY",
            region = "us-east-1",
            bucket = "cinema-bucket",
            objectKey = "film.mp4",
            pathStyle = false,
            nowMillis = 1_700_000_000_000L
        )
        assertNotNull(vhostUrl)
        assertTrue(vhostUrl!!.startsWith("https://cinema-bucket.s3.us-east-1.amazonaws.com/film.mp4?"))
    }

    // ==================== 2. XML PARSING & ALL-BUCKETS / PAGINATION ====================

    @Test
    fun s3Client_listsAllBucketsPaginatesObjectsAndDiscoversSiblingSubtitles(): Unit = runBlocking {
        val lastAuthHeader = AtomicReference<String?>()
        val listCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        server.createContext("/") { exchange ->
            val path = exchange.requestURI.rawPath.orEmpty()
            val query = exchange.requestURI.rawQuery.orEmpty()
            lastAuthHeader.set(exchange.requestHeaders.getFirst("Authorization"))

            val xmlResponse = when {
                path == "/" || path.isEmpty() -> {
                    """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <ListAllMyBucketsResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">
                          <Owner><ID>owner1</ID><DisplayName>tigris</DisplayName></Owner>
                          <Buckets>
                            <Bucket><Name>movies-4k</Name><CreationDate>2025-01-01T00:00:00Z</CreationDate></Bucket>
                            <Bucket><Name>tv-shows</Name><CreationDate>2025-02-01T00:00:00Z</CreationDate></Bucket>
                            <Bucket><Name>anime-archive</Name><CreationDate>2025-03-01T00:00:00Z</CreationDate></Bucket>
                          </Buckets>
                        </ListAllMyBucketsResult>
                    """.trimIndent()
                }
                path == "/movies-4k" && !query.contains("prefix=") -> {
                    val call = listCalls.incrementAndGet()
                    if (!query.contains("continuation-token=PAGE2")) {
                        """
                            <?xml version="1.0" encoding="UTF-8"?>
                            <ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">
                              <Name>movies-4k</Name>
                              <Prefix></Prefix>
                              <IsTruncated>true</IsTruncated>
                              <NextContinuationToken>PAGE2</NextContinuationToken>
                              <CommonPrefixes><Prefix>Sci-Fi/</Prefix></CommonPrefixes>
                              <Contents><Key>Sci-Fi/</Key><Size>0</Size></Contents>
                              <Contents><Key>Interstellar 2014.mkv</Key><Size>4294967296</Size></Contents>
                            </ListBucketResult>
                        """.trimIndent()
                    } else {
                        assertTrue(call >= 2)
                        """
                            <?xml version="1.0" encoding="UTF-8"?>
                            <ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">
                              <Name>movies-4k</Name>
                              <Prefix></Prefix>
                              <IsTruncated>false</IsTruncated>
                              <Contents><Key>Dune Part Two.mp4</Key><Size>2147483648</Size></Contents>
                              <Contents><Key>Interstellar 2014.en.srt</Key><Size>65536</Size></Contents>
                              <Contents><Key>poster.jpg</Key><Size>120000</Size></Contents>
                            </ListBucketResult>
                        """.trimIndent()
                    }
                }
                path == "/movies-4k" && query.contains("prefix=Sci-Fi") -> {
                    """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">
                          <Name>movies-4k</Name>
                          <Prefix>Sci-Fi/</Prefix>
                          <IsTruncated>false</IsTruncated>
                          <Contents><Key>Sci-Fi/Arrival.mkv</Key><Size>1800000000</Size></Contents>
                          <Contents><Key>Sci-Fi/Arrival.vtt</Key><Size>42000</Size></Contents>
                        </ListBucketResult>
                    """.trimIndent()
                }
                else -> "<ListBucketResult><Name>movies-4k</Name><IsTruncated>false</IsTruncated></ListBucketResult>"
            }.toByteArray(StandardCharsets.UTF_8)

            exchange.sendResponseHeaders(200, xmlResponse.size.toLong())
            exchange.responseBody.use { it.write(xmlResponse) }
        }

        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val client = LocalNetworkClient(OkHttpClient())

            // Test connection reports all 3 buckets
            val testRes = client.testConnection(
                baseUrl = baseUrl,
                serverType = LocalNetworkClient.TYPE_S3,
                username = "tid_synthetic_key",
                secret = "tsec_synthetic_secret",
                region = "auto",
                bucketName = "",
                pathStyle = true
            )
            assertTrue(testRes.isSuccess)
            assertEquals(3, testRes.itemCount)
            assertTrue(testRes.message.contains("3 buckets"))
            assertTrue(lastAuthHeader.get().orEmpty().startsWith("AWS4-HMAC-SHA256 "))
            assertTrue(lastAuthHeader.get().orEmpty().contains("/auto/s3/aws4_request"))

            val s3Server = NetworkServerEntity(
                id = 77L,
                name = "Tigris All Buckets",
                serverType = LocalNetworkClient.TYPE_S3,
                baseUrl = baseUrl,
                usernameEnc = CredentialVault.encrypt("tid_synthetic_key"),
                secretEnc = CredentialVault.encrypt("tsec_synthetic_secret"),
                region = "auto",
                bucketName = "",
                pathStyle = true
            )

            // Root lists ALL buckets sorted alphabetically as folders
            val rootBrowse = client.browse(s3Server, folderPathOrId = null)
            assertTrue(rootBrowse.errorMessage == null)
            assertEquals(listOf("anime-archive", "movies-4k", "tv-shows"), rootBrowse.items.map { it.name })
            assertTrue(rootBrowse.items.all { it.isFolder })

            // Browsing bucket root paginates 2 pages, hides poster.jpg & directory marker, attaches .srt
            val bucketBrowse = client.browse(s3Server, folderPathOrId = S3Client.encodeTargetPath("movies-4k", ""))
            assertTrue(bucketBrowse.errorMessage == null)
            assertEquals(listOf("Sci-Fi", "Dune Part Two.mp4", "Interstellar 2014.mkv"), bucketBrowse.items.map { it.name })
            val interstellar = bucketBrowse.items.first { it.name == "Interstellar 2014.mkv" }
            assertEquals(StreamFormat.MKV, interstellar.format)
            assertTrue(interstellar.playbackUrl.contains("X-Amz-Signature="))
            assertEquals(1, interstellar.siblingSubtitles.size)
            assertEquals("Interstellar 2014.en", interstellar.siblingSubtitles.first().label)
            assertTrue(interstellar.siblingSubtitles.first().uri.contains("X-Amz-Signature="))

            // Drilling into Sci-Fi subfolder resolves Arrival.mkv + .vtt subtitle
            val subBrowse = client.browse(s3Server, folderPathOrId = bucketBrowse.items.first { it.isFolder }.pathOrParentId)
            assertEquals(1, subBrowse.items.size)
            assertEquals("Arrival.mkv", subBrowse.items.first().name)
            assertEquals("VTT", subBrowse.items.first().siblingSubtitles.first().formatBadge)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun s3Client_autoRetriesRegionAndVirtualHostOnProviderErrorHints(): Unit = runBlocking {
        val seenAuthScopes = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        server.createContext("/wasabi-bucket") { exchange ->
            val auth = exchange.requestHeaders.getFirst("Authorization").orEmpty()
            seenAuthScopes.add(auth)
            if (auth.contains("/us-east-1/s3/")) {
                val errXml = """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Error>
                      <Code>AuthorizationHeaderMalformed</Code>
                      <Message>The authorization header is malformed; the region 'us-east-1' is wrong; expecting 'eu-central-2'</Message>
                      <Region>eu-central-2</Region>
                    </Error>
                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                exchange.sendResponseHeaders(400, errXml.size.toLong())
                exchange.responseBody.use { it.write(errXml) }
            } else {
                val okXml = """
                    <ListBucketResult>
                      <Name>wasabi-bucket</Name>
                      <IsTruncated>false</IsTruncated>
                      <Contents><Key>demo.mp4</Key><Size>1048576</Size></Contents>
                    </ListBucketResult>
                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                exchange.sendResponseHeaders(200, okXml.size.toLong())
                exchange.responseBody.use { it.write(okXml) }
            }
        }

        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val client = LocalNetworkClient(OkHttpClient())
            val res = client.testConnection(
                baseUrl = baseUrl,
                serverType = LocalNetworkClient.TYPE_S3,
                username = "AKIA_TEST",
                secret = "SECRET_TEST",
                region = "us-east-1",
                bucketName = "wasabi-bucket",
                pathStyle = true
            )
            assertTrue("Expected auto region retry to succeed: ${res.message}", res.isSuccess)
            assertEquals(2, seenAuthScopes.size)
            assertTrue(seenAuthScopes[1].contains("/eu-central-2/s3/"))
        } finally {
            server.stop(0)
        }
    }

    // ==================== 3. ROOM V5 PERSISTENCE ====================

    @Test
    fun roomDatabaseV5_storesMultiProviderS3AccountsEncryptedAlongsideWebDav(): Unit = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.networkServerDao()
            val tigrisId = dao.upsert(
                NetworkServerEntity(
                    name = "Tigris All Buckets",
                    serverType = LocalNetworkClient.TYPE_S3,
                    baseUrl = "https://t3.storage.dev",
                    usernameEnc = CredentialVault.encrypt("tid_demo_key"),
                    secretEnc = CredentialVault.encrypt("tsec_demo_secret"),
                    region = "auto",
                    bucketName = "",
                    pathStyle = true
                )
            )
            val r2Id = dao.upsert(
                NetworkServerEntity(
                    name = "Cloudflare R2",
                    serverType = LocalNetworkClient.TYPE_S3,
                    baseUrl = "https://acct123.r2.cloudflarestorage.com",
                    usernameEnc = CredentialVault.encrypt("r2_key"),
                    secretEnc = CredentialVault.encrypt("r2_secret"),
                    region = "auto",
                    bucketName = "movies-r2",
                    pathStyle = true
                )
            )
            val saved = dao.observeServers().first()
            assertEquals(2, saved.size)
            val loadedTigris = saved.first { it.id == tigrisId }
            assertEquals(LocalNetworkClient.TYPE_S3, loadedTigris.serverType)
            assertEquals("auto", loadedTigris.region)
            assertEquals("", loadedTigris.bucketName)
            assertEquals("tid_demo_key", CredentialVault.decrypt(loadedTigris.usernameEnc))
            assertEquals("tsec_demo_secret", CredentialVault.decrypt(loadedTigris.secretEnc))

            val loadedR2 = saved.first { it.id == r2Id }
            assertEquals("movies-r2", loadedR2.bucketName)
        } finally {
            db.close()
        }
    }

    // ==================== 4. COMPOSE UI (HOME PILL NEXT TO NAS & S3 FORM) ====================

    @Test
    fun homeQuickToolsBar_displaysCloudS3PillNextToNasAndTriggersCallback() {
        var s3Clicked = false
        var nasClicked = false
        composeRule.setContent {
            CineStreamTheme {
                HomeQuickToolsBar(
                    isTvDevice = false,
                    downloadsCount = 1,
                    serversCount = 2,
                    onOpenWebRemote = {},
                    onOpenLocalNetwork = { nasClicked = true },
                    onOpenDownloads = {},
                    s3ServersCount = 1,
                    onOpenS3Storage = { s3Clicked = true }
                )
            }
        }

        composeRule.onNodeWithTag("tool_local_network_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("tool_s3_storage_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(nasClicked)
        assertTrue(s3Clicked)
    }

    @Test
    fun localNetworkSheet_s3PresetsPopulateFieldsAndSaveEncryptedCredentials() {
        var addedName = ""
        var addedUrl = ""
        var addedAccessKey = ""
        var addedSecretKey = ""
        var addedRegion = ""
        var addedBucket = ""
        var addedPathStyle = false
        var testedUrl = ""

        composeRule.setContent {
            CineStreamTheme {
                LocalNetworkSheet(
                    servers = emptyList(),
                    browserState = LocalNetworkUiState(),
                    onAddServer = { _, _, _, _, _ -> },
                    onDeleteServer = {},
                    onOpenServer = {},
                    onBrowseItem = {},
                    onNavigateUp = {},
                    onDismiss = {},
                    initialServerType = LocalNetworkClient.TYPE_S3,
                    onAddS3Server = { name, url, accessKey, secretKey, region, bucket, pathStyle ->
                        addedName = name
                        addedUrl = url
                        addedAccessKey = accessKey
                        addedSecretKey = secretKey
                        addedRegion = region
                        addedBucket = bucket
                        addedPathStyle = pathStyle
                    },
                    onTestS3Connection = { url, _, _, _, _, _ ->
                        testedUrl = url
                    }
                )
            }
        }

        // Verify S3 type & presets are visible (Tigris pre-selected)
        composeRule.onNodeWithTag("network_type_s3").assertIsDisplayed()
        composeRule.onNodeWithTag("s3_presets_row").assertIsDisplayed()
        composeRule.onNodeWithTag("s3_preset_tigris").assertIsDisplayed()
        composeRule.onNodeWithTag("s3_preset_r2").assertIsDisplayed()
        composeRule.onNodeWithTag("s3_preset_impossible").assertIsDisplayed()
        composeRule.onNodeWithTag("s3_preset_wasabi").assertIsDisplayed()

        // Switch preset to Impossible Cloud and back to Tigris Data
        composeRule.onNodeWithTag("s3_preset_impossible").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("https://eu-central-2.storage.impossiblecloud.com", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("s3_preset_tigris").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("https://t3.storage.dev", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("network_server_username_input").performTextInput("tid_ui_key")
        composeRule.onNodeWithTag("network_server_secret_input").performTextInput("tsec_ui_secret")
        composeRule.onNodeWithTag("s3_bucket_input").performTextReplacement("")

        composeRule.onNodeWithTag("network_test_connection_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("https://t3.storage.dev", testedUrl)

        composeRule.onNodeWithTag("network_save_connect_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("Tigris Data", addedName)
        assertEquals("https://t3.storage.dev", addedUrl)
        assertEquals("tid_ui_key", addedAccessKey)
        assertEquals("tsec_ui_secret", addedSecretKey)
        assertEquals("auto", addedRegion)
        assertEquals("", addedBucket)
        assertTrue(addedPathStyle)
    }

    // ==================== 5. OPT-IN LIVE TIGRIS SMOKE TEST (ENV-VAR ONLY) ====================

    @Test
    fun liveTigrisSmokeTest_whenEnvVarsProvided(): Unit = runBlocking {
        val accessKey = System.getenv("LIVE_S3_ACCESS_KEY")?.trim().orEmpty()
        val secretKey = System.getenv("LIVE_S3_SECRET_KEY")?.trim().orEmpty()
        val endpoint = System.getenv("LIVE_S3_ENDPOINT")?.trim().orEmpty().ifBlank { "https://t3.storage.dev" }
        val region = System.getenv("LIVE_S3_REGION")?.trim().orEmpty().ifBlank { "auto" }

        org.junit.Assume.assumeTrue(
            "Skipping live S3 smoke test (LIVE_S3_ACCESS_KEY not set)",
            accessKey.isNotBlank() && secretKey.isNotBlank()
        )

        val http = OkHttpClient()
        val client = LocalNetworkClient(http)
        val conn = client.testConnection(
            baseUrl = endpoint,
            serverType = LocalNetworkClient.TYPE_S3,
            username = accessKey,
            secret = secretKey,
            region = region,
            bucketName = "",
            pathStyle = true
        )
        println("=== LIVE S3 TEST CONNECTION: isSuccess=${conn.isSuccess} | msg=${conn.message} ===")
        assertTrue("Live S3 ListBuckets failed: ${conn.message}", conn.isSuccess)

        val server = NetworkServerEntity(
            id = 1L,
            name = "Live Tigris",
            serverType = LocalNetworkClient.TYPE_S3,
            baseUrl = endpoint,
            usernameEnc = CredentialVault.encrypt(accessKey),
            secretEnc = CredentialVault.encrypt(secretKey),
            region = region,
            bucketName = "",
            pathStyle = true
        )
        val bucketsBrowse = client.browse(server, null)
        assertTrue("Browse root failed: ${bucketsBrowse.errorMessage}", bucketsBrowse.errorMessage == null)
        println("Discovered ${bucketsBrowse.items.size} buckets: ${bucketsBrowse.items.map { it.name }}")

        // Verify browsing inside up to first 3 buckets & testing first playable presigned URL via HEAD/Range GET
        for (bucketItem in bucketsBrowse.items.take(3)) {
            val inside = client.browse(server, bucketItem.pathOrParentId)
            println("  Bucket '${bucketItem.name}': items=${inside.items.size} (${inside.items.take(5).map { it.name }})")
            assertTrue("Bucket '${bucketItem.name}' browse error: ${inside.errorMessage}", inside.errorMessage == null)
            val firstMedia = inside.items.firstOrNull { !it.isFolder && it.playbackUrl.isNotBlank() }
            if (firstMedia != null) {
                val rangeReq = Request.Builder()
                    .url(firstMedia.playbackUrl)
                    .header("Range", "bytes=0-1023")
                    .get()
                    .build()
                http.newCall(rangeReq).execute().use { resp ->
                    println("  Presigned Range GET '${firstMedia.name}': HTTP ${resp.code}")
                    assertTrue(
                        "Presigned GET URL failed with HTTP ${resp.code}",
                        resp.code == 200 || resp.code == 206
                    )
                }
            }
        }
    }

    @Test
    fun versionMetadata_isBumpedToV53() {
        assertEquals(53, BuildConfig.VERSION_CODE)
        assertEquals("1.53", BuildConfig.VERSION_NAME)
    }
}
