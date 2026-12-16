package com.example.player

import com.example.data.NetworkServerEntity
import com.example.model.ExternalSubtitle
import com.example.model.StreamFormat
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class S3ProviderPreset(
    val id: String,
    val label: String,
    val defaultName: String,
    val endpointUrl: String,
    val defaultRegion: String,
    val defaultPathStyle: Boolean,
    val endpointHint: String
)

data class S3BucketInfo(
    val name: String,
    val creationDate: String? = null
)

data class S3ObjectEntry(
    val key: String,
    val sizeBytes: Long = 0L,
    val lastModified: String? = null
)

data class S3ListObjectsPage(
    val bucket: String,
    val prefix: String,
    val folders: List<String>,
    val objects: List<S3ObjectEntry>,
    val isTruncated: Boolean = false,
    val nextContinuationToken: String? = null
)

data class S3XmlError(
    val code: String = "",
    val message: String = "",
    val region: String = "",
    val endpoint: String = ""
)

/**
 * Universal S3-Compatible Object Storage Client (AWS Signature Version 4).
 *
 * Works with Tigris Data (`https://t3.storage.dev`), Cloudflare R2, Impossible Cloud,
 * Wasabi S3, AWS S3, Backblaze B2, MinIO, and any S3-compatible endpoint:
 * - Lists **all accessible buckets** at root (`ListBuckets`) or starts in an optional bucket.
 * - Browses bucket prefixes/folders with `ListObjectsV2` (`delimiter=/` + pagination).
 * - Generates AWS SigV4 **Presigned GET URLs** (valid 24h) for Media3 ExoPlayer,
 *   NextLib FFmpeg range seeking, offline downloads, and sibling subtitles (`.srt`, `.vtt`, `.ass`).
 * - Supports both path-style and virtual-hosted-style addressing with automatic fallback on
 *   provider redirects (`PermanentRedirect`, `AuthorizationHeaderMalformed`, HTTP 301/307/400).
 */
class S3Client(
    private val okHttpClient: OkHttpClient,
    private val clockMillisProvider: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val DEFAULT_PRESIGN_EXPIRY_SECONDS = 86_400L // 24 hours
        private const val MAX_LIST_PAGES = 10
        private const val EMPTY_PAYLOAD_SHA256 =
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        private const val UNSIGNED_PAYLOAD = "UNSIGNED-PAYLOAD"

        val PROVIDER_PRESETS: List<S3ProviderPreset> = listOf(
            S3ProviderPreset(
                id = "tigris",
                label = "Tigris Data",
                defaultName = "Tigris Data",
                endpointUrl = "https://t3.storage.dev",
                defaultRegion = "auto",
                defaultPathStyle = true,
                endpointHint = "https://t3.storage.dev"
            ),
            S3ProviderPreset(
                id = "r2",
                label = "Cloudflare R2",
                defaultName = "Cloudflare R2",
                endpointUrl = "https://ACCOUNT_ID.r2.cloudflarestorage.com",
                defaultRegion = "auto",
                defaultPathStyle = true,
                endpointHint = "https://<account-id>.r2.cloudflarestorage.com"
            ),
            S3ProviderPreset(
                id = "impossible",
                label = "Impossible Cloud",
                defaultName = "Impossible Cloud",
                endpointUrl = "https://eu-central-2.storage.impossiblecloud.com",
                defaultRegion = "eu-central-2",
                defaultPathStyle = true,
                endpointHint = "https://eu-central-2.storage.impossiblecloud.com"
            ),
            S3ProviderPreset(
                id = "wasabi",
                label = "Wasabi S3",
                defaultName = "Wasabi S3",
                endpointUrl = "https://s3.wasabisys.com",
                defaultRegion = "us-east-1",
                defaultPathStyle = true,
                endpointHint = "https://s3.wasabisys.com (or s3.<region>.wasabisys.com)"
            ),
            S3ProviderPreset(
                id = "aws",
                label = "AWS S3",
                defaultName = "Amazon S3",
                endpointUrl = "https://s3.us-east-1.amazonaws.com",
                defaultRegion = "us-east-1",
                defaultPathStyle = false,
                endpointHint = "https://s3.<region>.amazonaws.com"
            ),
            S3ProviderPreset(
                id = "custom",
                label = "Custom S3",
                defaultName = "S3 Storage",
                endpointUrl = "",
                defaultRegion = "us-east-1",
                defaultPathStyle = true,
                endpointHint = "https://s3.your-provider.com"
            )
        )

        fun normalizeEndpointUrl(rawUrl: String): String {
            return LocalNetworkClient.normalizeBaseUrl(rawUrl)
        }

        fun normalizeRegion(rawRegion: String): String {
            val cleaned = rawRegion.trim()
            return if (cleaned.isEmpty()) "auto" else cleaned
        }

        fun encodeTargetPath(bucket: String, prefix: String = ""): String {
            val cleanBucket = bucket.trim().trim('/')
            if (cleanBucket.isEmpty()) return ""
            val cleanPrefix = prefix.trimStart('/')
            return "s3://$cleanBucket/$cleanPrefix"
        }

        fun decodeTargetPath(target: String?): Pair<String, String>? {
            val trimmed = target?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val withoutScheme = if (trimmed.startsWith("s3://", ignoreCase = true)) {
                trimmed.substring(5)
            } else {
                trimmed
            }.trimStart('/')
            if (withoutScheme.isEmpty()) return null
            val slashIdx = withoutScheme.indexOf('/')
            return if (slashIdx < 0) {
                withoutScheme to ""
            } else {
                val bucket = withoutScheme.substring(0, slashIdx)
                val prefix = withoutScheme.substring(slashIdx + 1)
                if (bucket.isBlank()) null else bucket to prefix
            }
        }

        /**
         * RFC 3986 URI encoding strictly matching AWS Signature Version 4 rules.
         * Unreserved characters: `A-Z`, `a-z`, `0-9`, `-`, `_`, `.`, `~`.
         */
        fun awsUriEncode(value: String, encodeSlash: Boolean = true): String {
            if (value.isEmpty()) return ""
            val bytes = value.toByteArray(Charsets.UTF_8)
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                val ch = (b.toInt() and 0xFF)
                val isUnreserved =
                    (ch in 'A'.code..'Z'.code) ||
                        (ch in 'a'.code..'z'.code) ||
                        (ch in '0'.code..'9'.code) ||
                        ch == '-'.code ||
                        ch == '_'.code ||
                        ch == '.'.code ||
                        ch == '~'.code
                if (isUnreserved || (!encodeSlash && ch == '/'.code)) {
                    sb.append(ch.toChar())
                } else {
                    sb.append('%')
                    sb.append(HEX_CHARS[(ch ushr 4) and 0x0F])
                    sb.append(HEX_CHARS[ch and 0x0F])
                }
            }
            return sb.toString()
        }

        private val HEX_CHARS = "0123456789ABCDEF".toCharArray()

        internal fun sha256Hex(input: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input)
            return toLowerHex(digest)
        }

        internal fun hmacSha256(key: ByteArray, data: String): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            return mac.doFinal(data.toByteArray(Charsets.UTF_8))
        }

        internal fun deriveSigningKey(
            secretAccessKey: String,
            dateStamp: String,
            region: String,
            service: String = "s3"
        ): ByteArray {
            val kDate = hmacSha256("AWS4$secretAccessKey".toByteArray(Charsets.UTF_8), dateStamp)
            val kRegion = hmacSha256(kDate, region)
            val kService = hmacSha256(kRegion, service)
            return hmacSha256(kService, "aws4_request")
        }

        private fun toLowerHex(bytes: ByteArray): String {
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                sb.append(LOWER_HEX_CHARS[(v ushr 4) and 0x0F])
                sb.append(LOWER_HEX_CHARS[v and 0x0F])
            }
            return sb.toString()
        }

        private val LOWER_HEX_CHARS = "0123456789abcdef".toCharArray()

        internal fun formatAmzTimestamps(epochMs: Long): Pair<String, String> {
            val utc = TimeZone.getTimeZone("UTC")
            val amzFormat = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply {
                timeZone = utc
            }
            val dateFormat = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
                timeZone = utc
            }
            val d = Date(epochMs)
            return amzFormat.format(d) to dateFormat.format(d)
        }

        internal fun buildHostHeader(url: okhttp3.HttpUrl): String {
            val isDefaultPort =
                (url.scheme == "https" && url.port == 443) ||
                    (url.scheme == "http" && url.port == 80)
            return if (isDefaultPort) url.host else "${url.host}:${url.port}"
        }

        internal fun canonicalizeQueryParams(params: List<Pair<String, String>>): String {
            if (params.isEmpty()) return ""
            return params
                .map { (k, v) -> awsUriEncode(k, encodeSlash = true) to awsUriEncode(v, encodeSlash = true) }
                .sortedWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })
                .joinToString("&") { (k, v) -> "$k=$v" }
        }

        internal fun buildObjectEndpointAndCanonicalUri(
            baseEndpointUrl: String,
            bucket: String?,
            key: String?,
            pathStyle: Boolean
        ): Triple<String, String, String>? {
            val parsed = normalizeEndpointUrl(baseEndpointUrl).toHttpUrlOrNull() ?: return null
            val cleanBucket = bucket?.trim()?.trim('/').orEmpty()
            val cleanKey = key?.trimStart('/').orEmpty()

            val baseSegments = parsed.pathSegments.filter { it.isNotEmpty() }
            val targetHost: String
            val pathSegments: List<String>

            if (cleanBucket.isEmpty()) {
                targetHost = parsed.host
                pathSegments = baseSegments
            } else if (pathStyle) {
                targetHost = parsed.host
                pathSegments = baseSegments + cleanBucket + if (cleanKey.isNotEmpty()) listOf(cleanKey) else emptyList()
            } else {
                // Virtual-hosted-style: <bucket>.<endpoint-host>
                targetHost = "$cleanBucket.${parsed.host}"
                pathSegments = baseSegments + if (cleanKey.isNotEmpty()) listOf(cleanKey) else emptyList()
            }

            val hostHeader = run {
                val isDefaultPort =
                    (parsed.scheme == "https" && parsed.port == 443) ||
                        (parsed.scheme == "http" && parsed.port == 80)
                if (isDefaultPort) targetHost else "$targetHost:${parsed.port}"
            }

            val canonicalUri = buildString {
                if (baseSegments.isNotEmpty()) {
                    for (seg in baseSegments) {
                        append('/')
                        append(awsUriEncode(seg, encodeSlash = true))
                    }
                }
                if (cleanBucket.isNotEmpty() && pathStyle) {
                    append('/')
                    append(awsUriEncode(cleanBucket, encodeSlash = true))
                }
                if (cleanKey.isNotEmpty()) {
                    append('/')
                    append(awsUriEncode(cleanKey, encodeSlash = false))
                }
                if (isEmpty()) append('/')
            }

            val schemeAuthority = "${parsed.scheme}://$hostHeader"
            return Triple(schemeAuthority, hostHeader, canonicalUri)
        }

        fun createPresignedGetUrl(
            baseEndpointUrl: String,
            accessKeyId: String,
            secretAccessKey: String,
            region: String,
            bucket: String,
            objectKey: String,
            pathStyle: Boolean = true,
            expiresSeconds: Long = DEFAULT_PRESIGN_EXPIRY_SECONDS,
            nowMillis: Long = System.currentTimeMillis()
        ): String? {
            if (accessKeyId.isBlank() || secretAccessKey.isBlank() || bucket.isBlank() || objectKey.isBlank()) {
                return null
            }
            val (schemeAuthority, hostHeader, canonicalUri) = buildObjectEndpointAndCanonicalUri(
                baseEndpointUrl = baseEndpointUrl,
                bucket = bucket,
                key = objectKey,
                pathStyle = pathStyle
            ) ?: return null

            val safeRegion = normalizeRegion(region)
            val (amzDate, dateStamp) = formatAmzTimestamps(nowMillis)
            val credentialScope = "$dateStamp/$safeRegion/s3/aws4_request"
            val boundedExpiry = expiresSeconds.coerceIn(60L, 604_800L)

            val queryParams = listOf(
                "X-Amz-Algorithm" to "AWS4-HMAC-SHA256",
                "X-Amz-Credential" to "$accessKeyId/$credentialScope",
                "X-Amz-Date" to amzDate,
                "X-Amz-Expires" to boundedExpiry.toString(),
                "X-Amz-SignedHeaders" to "host"
            )
            val canonicalQuery = canonicalizeQueryParams(queryParams)
            val canonicalHeaders = "host:$hostHeader\n"
            val canonicalRequest = buildString {
                append("GET\n")
                append(canonicalUri).append('\n')
                append(canonicalQuery).append('\n')
                append(canonicalHeaders).append('\n')
                append("host\n")
                append(UNSIGNED_PAYLOAD)
            }
            val stringToSign = buildString {
                append("AWS4-HMAC-SHA256\n")
                append(amzDate).append('\n')
                append(credentialScope).append('\n')
                append(sha256Hex(canonicalRequest.toByteArray(Charsets.UTF_8)))
            }
            val signingKey = deriveSigningKey(secretAccessKey, dateStamp, safeRegion)
            val signature = toLowerHex(hmacSha256(signingKey, stringToSign))
            return "$schemeAuthority$canonicalUri?$canonicalQuery&X-Amz-Signature=$signature"
        }

        fun parseListBucketsXml(xml: String): List<S3BucketInfo> {
            val buckets = mutableListOf<S3BucketInfo>()
            val parser = newSafePullParser(xml)
            var inBucket = false
            var name = ""
            var creationDate: String? = null

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name?.lowercase(Locale.US)) {
                        "bucket" -> {
                            inBucket = true
                            name = ""
                            creationDate = null
                        }
                        "name" -> if (inBucket) name = parser.nextText().trim()
                        "creationdate" -> if (inBucket) creationDate = parser.nextText().trim().ifEmpty { null }
                    }
                    XmlPullParser.END_TAG -> {
                        if (parser.name.equals("bucket", ignoreCase = true) && inBucket) {
                            if (name.isNotBlank()) {
                                buckets.add(S3BucketInfo(name = name, creationDate = creationDate))
                            }
                            inBucket = false
                        }
                    }
                }
                event = parser.next()
            }
            return buckets.sortedBy { it.name.lowercase(Locale.US) }
        }

        fun parseListObjectsV2Xml(xml: String): S3ListObjectsPage {
            val folders = mutableListOf<String>()
            val objects = mutableListOf<S3ObjectEntry>()
            val parser = newSafePullParser(xml)

            var bucket = ""
            var prefix = ""
            var isTruncated = false
            var nextToken: String? = null

            var inCommonPrefixes = false
            var inContents = false
            var objKey = ""
            var objSize = 0L
            var objLastMod: String? = null

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name?.lowercase(Locale.US)) {
                            "name" -> if (!inContents && !inCommonPrefixes) bucket = parser.nextText().trim()
                            "prefix" -> {
                                val text = parser.nextText()
                                if (inCommonPrefixes) {
                                    if (text.isNotEmpty()) folders.add(text)
                                } else if (!inContents && prefix.isEmpty()) {
                                    prefix = text
                                }
                            }
                            "istruncated" -> isTruncated = parser.nextText().trim().equals("true", ignoreCase = true)
                            "nextcontinuationtoken" -> {
                                val token = parser.nextText().trim()
                                if (token.isNotEmpty()) nextToken = token
                            }
                            "commonprefixes" -> inCommonPrefixes = true
                            "contents" -> {
                                inContents = true
                                objKey = ""
                                objSize = 0L
                                objLastMod = null
                            }
                            "key" -> if (inContents) objKey = parser.nextText()
                            "size" -> if (inContents) objSize = parser.nextText().trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                            "lastmodified" -> if (inContents) objLastMod = parser.nextText().trim().ifEmpty { null }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        when (parser.name?.lowercase(Locale.US)) {
                            "commonprefixes" -> inCommonPrefixes = false
                            "contents" -> {
                                if (inContents && objKey.isNotBlank()) {
                                    objects.add(
                                        S3ObjectEntry(
                                            key = objKey,
                                            sizeBytes = objSize,
                                            lastModified = objLastMod
                                        )
                                    )
                                }
                                inContents = false
                            }
                        }
                    }
                }
                event = parser.next()
            }

            return S3ListObjectsPage(
                bucket = bucket,
                prefix = prefix,
                folders = folders.distinct(),
                objects = objects,
                isTruncated = isTruncated,
                nextContinuationToken = nextToken
            )
        }

        fun parseS3ErrorXml(xml: String): S3XmlError? {
            if (!xml.contains("<Error", ignoreCase = true)) return null
            return runCatching {
                val parser = newSafePullParser(xml)
                var code = ""
                var message = ""
                var region = ""
                var endpoint = ""
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG) {
                        when (parser.name?.lowercase(Locale.US)) {
                            "code" -> code = parser.nextText().trim()
                            "message" -> message = parser.nextText().trim()
                            "region" -> region = parser.nextText().trim()
                            "endpoint" -> endpoint = parser.nextText().trim()
                        }
                    }
                    event = parser.next()
                }
                S3XmlError(code = code, message = message, region = region, endpoint = endpoint)
            }.getOrNull()
        }

        private fun newSafePullParser(xml: String): XmlPullParser {
            val factory = XmlPullParserFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
            }
            return factory.newPullParser().apply {
                setInput(StringReader(xml))
            }
        }
    }

    internal fun buildSignedGetRequest(
        baseEndpointUrl: String,
        accessKeyId: String,
        secretAccessKey: String,
        region: String,
        bucket: String? = null,
        key: String? = null,
        queryParams: List<Pair<String, String>> = emptyList(),
        pathStyle: Boolean = true
    ): Request? {
        if (accessKeyId.isBlank() || secretAccessKey.isBlank()) return null
        val (schemeAuthority, hostHeader, canonicalUri) = buildObjectEndpointAndCanonicalUri(
            baseEndpointUrl = baseEndpointUrl,
            bucket = bucket,
            key = key,
            pathStyle = pathStyle
        ) ?: return null

        val safeRegion = normalizeRegion(region)
        val (amzDate, dateStamp) = formatAmzTimestamps(clockMillisProvider())
        val credentialScope = "$dateStamp/$safeRegion/s3/aws4_request"
        val canonicalQuery = canonicalizeQueryParams(queryParams)

        val canonicalHeaders =
            "host:$hostHeader\n" +
                "x-amz-content-sha256:$EMPTY_PAYLOAD_SHA256\n" +
                "x-amz-date:$amzDate\n"
        val signedHeaders = "host;x-amz-content-sha256;x-amz-date"

        val canonicalRequest = buildString {
            append("GET\n")
            append(canonicalUri).append('\n')
            append(canonicalQuery).append('\n')
            append(canonicalHeaders).append('\n')
            append(signedHeaders).append('\n')
            append(EMPTY_PAYLOAD_SHA256)
        }
        val stringToSign = buildString {
            append("AWS4-HMAC-SHA256\n")
            append(amzDate).append('\n')
            append(credentialScope).append('\n')
            append(sha256Hex(canonicalRequest.toByteArray(Charsets.UTF_8)))
        }
        val signingKey = deriveSigningKey(secretAccessKey, dateStamp, safeRegion)
        val signature = toLowerHex(hmacSha256(signingKey, stringToSign))
        val authorization =
            "AWS4-HMAC-SHA256 Credential=$accessKeyId/$credentialScope, SignedHeaders=$signedHeaders, Signature=$signature"

        val fullUrl = if (canonicalQuery.isEmpty()) {
            "$schemeAuthority$canonicalUri"
        } else {
            "$schemeAuthority$canonicalUri?$canonicalQuery"
        }

        return Request.Builder()
            .url(fullUrl)
            .get()
            .header("Host", hostHeader)
            .header("x-amz-date", amzDate)
            .header("x-amz-content-sha256", EMPTY_PAYLOAD_SHA256)
            .header("Authorization", authorization)
            .header("Accept", "application/xml, text/xml;q=0.9, */*;q=0.1")
            .header("User-Agent", CinePlayerManager.DEFAULT_USER_AGENT)
            .build()
    }

    private data class S3HttpResponse(
        val code: Int,
        val body: String,
        val effectiveEndpoint: String,
        val effectiveRegion: String,
        val effectivePathStyle: Boolean,
        val errorMessage: String? = null
    )

    private fun executeS3GetWithAutoNegotiation(
        baseEndpointUrl: String,
        accessKeyId: String,
        secretAccessKey: String,
        region: String,
        bucket: String?,
        key: String?,
        queryParams: List<Pair<String, String>>,
        pathStyle: Boolean
    ): S3HttpResponse {
        var curEndpoint = normalizeEndpointUrl(baseEndpointUrl)
        var curRegion = normalizeRegion(region)
        var curPathStyle = pathStyle

        for (attempt in 0 until 3) {
            val req = buildSignedGetRequest(
                baseEndpointUrl = curEndpoint,
                accessKeyId = accessKeyId,
                secretAccessKey = secretAccessKey,
                region = curRegion,
                bucket = bucket,
                key = key,
                queryParams = queryParams,
                pathStyle = curPathStyle
            ) ?: return S3HttpResponse(
                code = 0,
                body = "",
                effectiveEndpoint = curEndpoint,
                effectiveRegion = curRegion,
                effectivePathStyle = curPathStyle,
                errorMessage = "Enter a valid S3 Endpoint URL, Access Key ID, and Secret Access Key."
            )

            okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    return S3HttpResponse(
                        code = resp.code,
                        body = body,
                        effectiveEndpoint = curEndpoint,
                        effectiveRegion = curRegion,
                        effectivePathStyle = curPathStyle
                    )
                }

                val xmlErr = parseS3ErrorXml(body)
                val codeName = xmlErr?.code.orEmpty()
                val shouldRetryAlternate = attempt < 2 && (
                    resp.code in setOf(301, 307, 400) && (
                        codeName.equals("PermanentRedirect", ignoreCase = true) ||
                            codeName.equals("TemporaryRedirect", ignoreCase = true) ||
                            codeName.equals("AuthorizationHeaderMalformed", ignoreCase = true) ||
                            codeName.equals("InvalidBucketName", ignoreCase = true) ||
                            codeName.equals("IllegalLocationConstraintException", ignoreCase = true) ||
                            xmlErr?.message?.contains("virtual-hosted", ignoreCase = true) == true ||
                            xmlErr?.message?.contains("path-style", ignoreCase = true) == true
                        )
                    )

                if (shouldRetryAlternate) {
                    var changed = false
                    if (!xmlErr?.region.isNullOrBlank() && !xmlErr!!.region.equals(curRegion, ignoreCase = true)) {
                        curRegion = xmlErr.region
                        changed = true
                    }
                    val hintsEndpointStyle = !xmlErr?.endpoint.isNullOrBlank() ||
                        codeName.equals("PermanentRedirect", ignoreCase = true) ||
                        codeName.equals("TemporaryRedirect", ignoreCase = true) ||
                        xmlErr?.message?.contains("virtual-hosted", ignoreCase = true) == true ||
                        xmlErr?.message?.contains("path-style", ignoreCase = true) == true
                    if (!xmlErr?.endpoint.isNullOrBlank() && bucket != null) {
                        val hinted = xmlErr!!.endpoint.trim()
                        val bPrefix = "${bucket.lowercase(Locale.US)}."
                        if (hinted.lowercase(Locale.US).startsWith(bPrefix)) {
                            val strippedHost = hinted.substring(bPrefix.length)
                            val scheme = curEndpoint.substringBefore("://", "https")
                            curEndpoint = "$scheme://$strippedHost"
                            curPathStyle = false
                            changed = true
                        }
                    } else if (bucket != null && (!changed || hintsEndpointStyle)) {
                        curPathStyle = !curPathStyle
                        changed = true
                    }
                    if (changed) continue
                }

                val readableError = formatReadableS3Error(resp.code, xmlErr, bucket)
                return S3HttpResponse(
                    code = resp.code,
                    body = body,
                    effectiveEndpoint = curEndpoint,
                    effectiveRegion = curRegion,
                    effectivePathStyle = curPathStyle,
                    errorMessage = readableError
                )
            }
        }

        return S3HttpResponse(
            code = 0,
            body = "",
            effectiveEndpoint = curEndpoint,
            effectiveRegion = curRegion,
            effectivePathStyle = curPathStyle,
            errorMessage = "S3 request failed after retries."
        )
    }

    private fun formatReadableS3Error(httpCode: Int, err: S3XmlError?, bucket: String?): String {
        val code = err?.code.orEmpty()
        val msg = err?.message.orEmpty()
        return when {
            code.equals("InvalidAccessKeyId", ignoreCase = true) ->
                "Invalid S3 Access Key ID."
            code.equals("SignatureDoesNotMatch", ignoreCase = true) ->
                "S3 Signature mismatch — check Secret Access Key and Region."
            code.equals("AccessDenied", ignoreCase = true) || httpCode == 403 ->
                if (bucket.isNullOrBlank()) {
                    "Access denied (HTTP 403) — if your key is bucket-scoped, enter a Default Bucket Name."
                } else {
                    "Access denied (HTTP 403) for bucket \"$bucket\" — check key permissions."
                }
            code.equals("NoSuchBucket", ignoreCase = true) || httpCode == 404 ->
                if (!bucket.isNullOrBlank()) "Bucket \"$bucket\" not found (HTTP 404)." else "S3 endpoint not found (HTTP 404)."
            httpCode == 401 -> "S3 authentication failed (HTTP 401)."
            httpCode == 429 -> "S3 provider rate-limited request (HTTP 429) — retry shortly."
            msg.isNotBlank() -> "S3 ${code.ifBlank { "HTTP $httpCode" }}: $msg"
            else -> "S3 HTTP $httpCode"
        }
    }

    fun testConnection(
        endpointUrl: String,
        accessKeyId: String,
        secretAccessKey: String,
        region: String = "auto",
        defaultBucket: String = "",
        pathStyle: Boolean = true
    ): NetworkConnectionTestResult {
        val cleanEndpoint = normalizeEndpointUrl(endpointUrl)
        if (cleanEndpoint.isBlank()) {
            return NetworkConnectionTestResult(
                isSuccess = false,
                message = "Enter a valid http:// or https:// S3 endpoint URL."
            )
        }
        if (accessKeyId.isBlank() || secretAccessKey.isBlank()) {
            return NetworkConnectionTestResult(
                isSuccess = false,
                message = "Enter both S3 Access Key ID and Secret Access Key."
            )
        }

        val cleanBucket = defaultBucket.trim().trim('/')
        return runCatching {
            if (cleanBucket.isEmpty()) {
                val res = executeS3GetWithAutoNegotiation(
                    baseEndpointUrl = cleanEndpoint,
                    accessKeyId = accessKeyId.trim(),
                    secretAccessKey = secretAccessKey,
                    region = region,
                    bucket = null,
                    key = null,
                    queryParams = emptyList(),
                    pathStyle = true
                )
                if (res.errorMessage != null) {
                    NetworkConnectionTestResult(isSuccess = false, message = res.errorMessage)
                } else {
                    val buckets = parseListBucketsXml(res.body)
                    NetworkConnectionTestResult(
                        isSuccess = true,
                        message = "Connected · ${buckets.size} bucket${if (buckets.size == 1) "" else "s"} available",
                        itemCount = buckets.size
                    )
                }
            } else {
                val browseRes = browseBucketPrefix(
                    endpointUrl = cleanEndpoint,
                    accessKeyId = accessKeyId.trim(),
                    secretAccessKey = secretAccessKey,
                    region = region,
                    bucket = cleanBucket,
                    prefix = "",
                    pathStyle = pathStyle
                )
                if (browseRes.errorMessage != null) {
                    NetworkConnectionTestResult(isSuccess = false, message = browseRes.errorMessage)
                } else {
                    val folders = browseRes.items.count { it.isFolder }
                    val media = browseRes.items.count { !it.isFolder }
                    NetworkConnectionTestResult(
                        isSuccess = true,
                        message = "Connected to \"$cleanBucket\" · $folders folder${if (folders == 1) "" else "s"}, $media playable file${if (media == 1) "" else "s"}",
                        itemCount = browseRes.items.size
                    )
                }
            }
        }.getOrElse { err ->
            NetworkConnectionTestResult(
                isSuccess = false,
                message = err.message ?: "S3 connection failed"
            )
        }
    }

    fun browse(
        server: NetworkServerEntity,
        folderPathOrId: String? = null
    ): NetworkBrowseResult {
        val accessKeyId = CredentialVault.decrypt(server.usernameEnc).trim()
        val secretAccessKey = CredentialVault.decrypt(server.secretEnc)
        val cleanEndpoint = normalizeEndpointUrl(server.baseUrl)
        if (cleanEndpoint.isBlank()) {
            return NetworkBrowseResult(
                items = emptyList(),
                errorMessage = "Invalid S3 endpoint URL. Edit this account to fix it."
            )
        }
        if (accessKeyId.isBlank() || secretAccessKey.isBlank()) {
            return NetworkBrowseResult(
                items = emptyList(),
                errorMessage = "Missing S3 Access Key ID or Secret Access Key."
            )
        }

        val region = normalizeRegion(server.region)
        val defaultBucket = server.bucketName.trim().trim('/')
        val decodedTarget = decodeTargetPath(folderPathOrId)

        return runCatching {
            if (decodedTarget == null) {
                if (defaultBucket.isNotEmpty()) {
                    browseBucketPrefix(
                        endpointUrl = cleanEndpoint,
                        accessKeyId = accessKeyId,
                        secretAccessKey = secretAccessKey,
                        region = region,
                        bucket = defaultBucket,
                        prefix = "",
                        pathStyle = server.pathStyle
                    )
                } else {
                    listAllBucketsAsItems(
                        endpointUrl = cleanEndpoint,
                        accessKeyId = accessKeyId,
                        secretAccessKey = secretAccessKey,
                        region = region
                    )
                }
            } else {
                val (bucket, prefix) = decodedTarget
                browseBucketPrefix(
                    endpointUrl = cleanEndpoint,
                    accessKeyId = accessKeyId,
                    secretAccessKey = secretAccessKey,
                    region = region,
                    bucket = bucket,
                    prefix = prefix,
                    pathStyle = server.pathStyle
                )
            }
        }.getOrElse { err ->
            NetworkBrowseResult(
                items = emptyList(),
                errorMessage = err.message ?: "S3 browse failed"
            )
        }
    }

    private fun listAllBucketsAsItems(
        endpointUrl: String,
        accessKeyId: String,
        secretAccessKey: String,
        region: String
    ): NetworkBrowseResult {
        val res = executeS3GetWithAutoNegotiation(
            baseEndpointUrl = endpointUrl,
            accessKeyId = accessKeyId,
            secretAccessKey = secretAccessKey,
            region = region,
            bucket = null,
            key = null,
            queryParams = emptyList(),
            pathStyle = true
        )
        if (res.errorMessage != null) {
            return NetworkBrowseResult(items = emptyList(), errorMessage = res.errorMessage)
        }
        val buckets = parseListBucketsXml(res.body)
        val items = buckets.map { b ->
            val target = encodeTargetPath(b.name, "")
            NetworkBrowserItem(
                id = target,
                name = b.name,
                isFolder = true,
                pathOrParentId = target
            )
        }
        return NetworkBrowseResult(items = items)
    }

    private fun browseBucketPrefix(
        endpointUrl: String,
        accessKeyId: String,
        secretAccessKey: String,
        region: String,
        bucket: String,
        prefix: String,
        pathStyle: Boolean
    ): NetworkBrowseResult {
        val normalizedPrefix = prefix.trimStart('/').let {
            if (it.isEmpty() || it.endsWith('/')) it else "$it/"
        }

        val allFolders = linkedSetOf<String>()
        val allObjects = mutableListOf<S3ObjectEntry>()
        var continuationToken: String? = null
        var negotiatedEndpoint = endpointUrl
        var negotiatedRegion = region
        var negotiatedPathStyle = pathStyle

        for (pageIndex in 0 until MAX_LIST_PAGES) {
            val queryParams = buildList {
                add("list-type" to "2")
                add("delimiter" to "/")
                add("max-keys" to "1000")
                if (normalizedPrefix.isNotEmpty()) {
                    add("prefix" to normalizedPrefix)
                }
                if (!continuationToken.isNullOrBlank()) {
                    add("continuation-token" to continuationToken!!)
                }
            }

            val res = executeS3GetWithAutoNegotiation(
                baseEndpointUrl = negotiatedEndpoint,
                accessKeyId = accessKeyId,
                secretAccessKey = secretAccessKey,
                region = negotiatedRegion,
                bucket = bucket,
                key = null,
                queryParams = queryParams,
                pathStyle = negotiatedPathStyle
            )
            if (res.errorMessage != null) {
                return NetworkBrowseResult(items = emptyList(), errorMessage = res.errorMessage)
            }
            negotiatedEndpoint = res.effectiveEndpoint
            negotiatedRegion = res.effectiveRegion
            negotiatedPathStyle = res.effectivePathStyle

            val page = parseListObjectsV2Xml(res.body)
            allFolders.addAll(page.folders)
            allObjects.addAll(page.objects)
            if (!page.isTruncated || page.nextContinuationToken.isNullOrBlank()) {
                break
            }
            continuationToken = page.nextContinuationToken
        }

        val nowMs = clockMillisProvider()
        val folderSubtitles = allObjects
            .asSequence()
            .filter { !it.key.endsWith('/') && it.key != normalizedPrefix }
            .mapNotNull { obj ->
                val displayName = obj.key.removePrefix(normalizedPrefix).trim('/')
                if (displayName.isEmpty() || !LocalNetworkClient.isSubtitleFile(displayName)) {
                    null
                } else {
                    val presigned = createPresignedGetUrl(
                        baseEndpointUrl = negotiatedEndpoint,
                        accessKeyId = accessKeyId,
                        secretAccessKey = secretAccessKey,
                        region = negotiatedRegion,
                        bucket = bucket,
                        objectKey = obj.key,
                        pathStyle = negotiatedPathStyle,
                        nowMillis = nowMs
                    ) ?: return@mapNotNull null
                    val (mime, badge) = LocalNetworkClient.detectSubtitleMimeAndBadge(displayName)
                    ExternalSubtitle(
                        id = "s3_sub_${bucket}_${obj.key.hashCode()}",
                        label = displayName.substringBeforeLast('.').ifBlank { displayName },
                        uri = presigned,
                        mimeType = mime,
                        formatBadge = badge,
                        isLocalFile = false
                    )
                }
            }
            .toList()

        val resultItems = mutableListOf<NetworkBrowserItem>()

        for (folderPrefix in allFolders) {
            val cleanName = folderPrefix.removePrefix(normalizedPrefix).trimEnd('/')
            if (cleanName.isBlank()) continue
            val target = encodeTargetPath(bucket, folderPrefix)
            resultItems.add(
                NetworkBrowserItem(
                    id = target,
                    name = cleanName,
                    isFolder = true,
                    pathOrParentId = target
                )
            )
        }

        for (obj in allObjects) {
            if (obj.key.endsWith('/') || obj.key == normalizedPrefix) continue
            val fileName = obj.key.removePrefix(normalizedPrefix).trim('/')
            if (fileName.isEmpty() || !LocalNetworkClient.isPlayableMedia(fileName)) continue
            val presignedUrl = createPresignedGetUrl(
                baseEndpointUrl = negotiatedEndpoint,
                accessKeyId = accessKeyId,
                secretAccessKey = secretAccessKey,
                region = negotiatedRegion,
                bucket = bucket,
                objectKey = obj.key,
                pathStyle = negotiatedPathStyle,
                nowMillis = nowMs
            ) ?: continue
            val detectedFormat = LocalNetworkClient.detectFormatFromNameOrMime(fileName, null)
            resultItems.add(
                NetworkBrowserItem(
                    id = encodeTargetPath(bucket, obj.key),
                    name = fileName,
                    isFolder = false,
                    pathOrParentId = obj.key,
                    playbackUrl = presignedUrl,
                    format = detectedFormat,
                    sizeBytes = obj.sizeBytes,
                    requestHeaders = emptyMap(),
                    siblingSubtitles = folderSubtitles
                )
            )
        }

        return NetworkBrowseResult(
            items = resultItems.sortedWith(
                compareByDescending<NetworkBrowserItem> { it.isFolder }
                    .thenBy { it.name.lowercase(Locale.US) }
            )
        )
    }
}
