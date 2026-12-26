/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.features.vpn.appWebVpn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.OffsetDateTime
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

@Serializable
internal data class NuTubeChatAppearance(
    val position: String = "center_end",
    val size: String = "medium",
    val textColor: Int = 0xFFFFFFFF.toInt(),
    val nameColor: Int = 0xFF9BB8FF.toInt(),
    val backgroundOpacity: Int = 60,
)

internal val nuTubeChatPositions = listOf(
    "top_start", "top_center", "top_end",
    "center_start", "center", "center_end",
    "bottom_start", "bottom_center", "bottom_end",
)

internal val nuTubeChatSizes = listOf("small", "medium", "large")

internal val nuTubeChatColors = listOf(
    0xFFFFFFFF.toInt(),
    0xFFD0D0D0.toInt(),
    0xFFFFE066.toInt(),
    0xFF7FE3FF.toInt(),
    0xFF8CFF9E.toInt(),
    0xFFFF9B9B.toInt(),
)

internal val nuTubeChatOpacities = listOf(0, 25, 50, 75, 90)

internal fun nextChatPosition(value: String): String =
    nuTubeChatPositions[(nuTubeChatPositions.indexOf(value).coerceAtLeast(0) + 1) % nuTubeChatPositions.size]

internal fun nextChatSize(value: String): String =
    nuTubeChatSizes[(nuTubeChatSizes.indexOf(value).coerceAtLeast(0) + 1) % nuTubeChatSizes.size]

internal fun nextChatColor(value: Int): Int =
    nuTubeChatColors[(nuTubeChatColors.indexOf(value).coerceAtLeast(0) + 1) % nuTubeChatColors.size]

internal fun nextChatOpacity(value: Int): Int =
    nuTubeChatOpacities[(nuTubeChatOpacities.indexOf(value).coerceAtLeast(0) + 1) % nuTubeChatOpacities.size]

internal fun chatPositionLabel(value: String): String = when (value) {
    "top_start" -> tx(Res.string.wct_top_left)
    "top_center" -> tx(Res.string.wct_top_center)
    "top_end" -> tx(Res.string.wct_top_right)
    "center_start" -> tx(Res.string.wct_middle_left)
    "center" -> tx(Res.string.wct_center)
    "center_end" -> tx(Res.string.wct_middle_right)
    "bottom_start" -> tx(Res.string.wct_bottom_left)
    "bottom_center" -> tx(Res.string.wct_bottom_center)
    else -> tx(Res.string.wct_bottom_right)
}

internal fun chatSizeLabel(value: String): String = when (value) {
    "small" -> tx(Res.string.wct_small)
    "large" -> tx(Res.string.wct_large)
    else -> tx(Res.string.wct_medium)
}

internal fun chatColorLabel(value: Int): String = when (value) {
    nuTubeChatColors[0] -> tx(Res.string.wct_white)
    nuTubeChatColors[1] -> tx(Res.string.wct_light_grey)
    nuTubeChatColors[2] -> tx(Res.string.wct_yellow)
    nuTubeChatColors[3] -> tx(Res.string.wct_cyan)
    nuTubeChatColors[4] -> tx(Res.string.wct_green)
    nuTubeChatColors[5] -> tx(Res.string.wct_red)
    else -> tx(Res.string.wct_custom)
}

internal data class NuTubeChatLine(
    val id: String,
    val author: String,
    val message: String,
)

internal class NuTubeLiveChatClient(
    private val client: Call.Factory = OkHttpClient.Builder()
        .addInterceptor(appWebVpn(redirects = false))
        .followRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val endpoint: String = "https://www.youtube.com/youtubei/v1/live_chat/get_live_chat",
    private val minTimeoutMs: Long = 1_000L,
) {
    data class ChatBatch(
        val lines: List<NuTubeChatLine>,
        val continuation: String?,
        val timeoutMs: Long,
    )

    suspend fun pollChat(
        initialKey: String,
        onLines: (List<NuTubeChatLine>) -> Unit,
    ) {
        if (initialKey.isBlank()) return
        val buffer = LinkedHashMap<String, NuTubeChatLine>(MAX_BUFFER + 16)
        var continuation: String? = initialKey

        while (true) {
            coroutineContext.ensureActive()
            val key = continuation?.takeIf { it.isNotBlank() } ?: initialKey
            val batch = try {
                fetchBatch(key)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }

            if (batch == null) {
                delay(RETRY_DELAY_MS)
                continue
            }

            if (batch.lines.isNotEmpty()) {
                var changed = false
                for (line in batch.lines) {
                    if (line.id !in buffer) {
                        buffer[line.id] = line
                        changed = true
                    }
                }
                while (buffer.size > MAX_BUFFER) {
                    val oldest = buffer.keys.firstOrNull() ?: break
                    buffer.remove(oldest)
                }
                if (changed) {
                    onLines(buffer.values.toList())
                }
            }

            continuation = batch.continuation
            val waitMs = if (continuation.isNullOrBlank()) RETRY_DELAY_MS else batch.timeoutMs.coerceIn(minTimeoutMs, MAX_TIMEOUT_MS)
            delay(waitMs)
        }
    }

    private suspend fun fetchBatch(continuationKey: String): ChatBatch? {
        val locale = Locale.getDefault()
        val lang = locale.language.ifBlank { "en" }
        val region = locale.country.ifBlank { "US" }
        val payload = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "TVHTML5")
                    put("clientVersion", "7.20260901.15.00")
                    put("clientScreen", "WATCH")
                    put("userAgent", TvYouTubeAuth.TV_USER_AGENT)
                    put("browserName", "Cobalt")
                    put("browserVersion", "22.lts.3.306369-gold")
                    put("acceptLanguage", lang)
                    put("acceptRegion", region)
                    put("hl", locale.toLanguageTag())
                    put("gl", region)
                    put("utcOffsetMinutes", OffsetDateTime.now().offset.totalSeconds / 60)
                }
                putJsonObject("user") {
                    put("enableSafetyMode", false)
                    put("lockedSafetyMode", false)
                }
            }
            put("continuation", continuationKey)
        }
        val request = Request.Builder()
            .url(endpoint)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/tv")
            .header("User-Agent", TvYouTubeAuth.TV_USER_AGENT)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return client.newCall(request).readMusicResponse<ChatBatch?>(null) { response ->
            if (!response.isSuccessful) return@readMusicResponse null
            val source = response.body.source()
            if (source.request(2L * 1024 * 1024 + 1)) return@readMusicResponse null
            parseChatResponse(source.readUtf8())
        }
    }

    companion object {
        private const val MAX_BUFFER = 40
        private const val DEFAULT_TIMEOUT_MS = 5_000L
        private const val MAX_TIMEOUT_MS = 30_000L
        private const val RETRY_DELAY_MS = 5_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val jsonParser = Json { ignoreUnknownKeys = true }

        fun parseChatResponse(json: String): ChatBatch {
            val root = runCatching { jsonParser.parseToJsonElement(json) as? JsonObject }.getOrNull()
                ?: return ChatBatch(emptyList(), null, DEFAULT_TIMEOUT_MS)
            val liveChat = root.obj("continuationContents")?.obj("liveChatContinuation")
                ?: return ChatBatch(emptyList(), null, DEFAULT_TIMEOUT_MS)

            val lines = mutableListOf<NuTubeChatLine>()
            liveChat.objects("actions").forEach { action ->
                val item = action.obj("addChatItemAction")?.obj("item")
                    ?: action.obj("addBannerToLiveChatCommand")
                        ?.obj("bannerRenderer")
                        ?.obj("liveChatBannerRenderer")
                        ?.obj("contents")
                val textRenderer = item?.obj("liveChatTextMessageRenderer")
                val paidRenderer = item?.obj("liveChatPaidMessageRenderer")
                val renderer = textRenderer ?: paidRenderer ?: return@forEach

                val author = renderer.obj("authorName").runsText().trim()
                val rawMessage = renderer.obj("message").runsText().trim()
                val amount = paidRenderer?.obj("purchaseAmountText")?.runsText()?.trim().orEmpty()
                val message = when {
                    amount.isNotBlank() && rawMessage.isNotBlank() -> "[$amount] $rawMessage"
                    amount.isNotBlank() -> "[$amount]"
                    else -> rawMessage
                }
                if (author.isBlank() || message.isBlank()) return@forEach
                val id = renderer.str("id")?.takeIf { it.isNotBlank() }
                    ?: "${author}:${message.hashCode()}:${lines.size}"
                lines.add(NuTubeChatLine(id = id, author = author, message = message))
            }

            val contData = liveChat.objects("continuations").firstNotNullOfOrNull { entry ->
                entry.obj("timedContinuationData")
                    ?: entry.obj("invalidationContinuationData")
                    ?: entry.obj("reloadContinuationData")
            }
            val nextToken = contData?.str("continuation")?.takeIf { it.isNotBlank() }
            val timeoutMs = contData?.long("timeoutMs")?.takeIf { it > 0L } ?: DEFAULT_TIMEOUT_MS
            return ChatBatch(lines = lines, continuation = nextToken, timeoutMs = timeoutMs)
        }

        private fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.long(key: String) = (get(key) as? JsonPrimitive)?.longOrNull
        private fun JsonObject.obj(key: String) = get(key) as? JsonObject
        private fun JsonObject.objects(key: String) = (get(key) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

        private fun JsonObject?.runsText(): String {
            if (this == null) return ""
            str("simpleText")?.let { return it }
            return objects("runs").joinToString("") { run ->
                run.str("text") ?: run.obj("emoji")?.let { emoji ->
                    val shortcuts = (emoji["shortcuts"] as? JsonArray)
                        ?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }
                    shortcuts ?: emoji.str("emojiId").orEmpty()
                }.orEmpty()
            }
        }
    }
}

@Composable
internal fun BoxScope.NuTubeChatOverlay(
    lines: List<NuTubeChatLine>,
    appearance: NuTubeChatAppearance,
) {
    val alignment = when (appearance.position) {
        "top_start" -> Alignment.TopStart
        "top_center" -> Alignment.TopCenter
        "top_end" -> Alignment.TopEnd
        "center_start" -> Alignment.CenterStart
        "center" -> Alignment.Center
        "center_end" -> Alignment.CenterEnd
        "bottom_start" -> Alignment.BottomStart
        "bottom_center" -> Alignment.BottomCenter
        "bottom_end" -> Alignment.BottomEnd
        else -> Alignment.CenterEnd
    }
    val width: androidx.compose.ui.unit.Dp
    val fontSize: androidx.compose.ui.unit.TextUnit
    val visibleLines: Int
    when (appearance.size) {
        "small" -> { width = 250.dp; fontSize = 11.sp; visibleLines = 8 }
        "large" -> { width = 420.dp; fontSize = 14.sp; visibleLines = 16 }
        else -> { width = 320.dp; fontSize = 12.sp; visibleLines = 12 }
    }
    val textColor = Color(appearance.textColor)
    val nameColor = Color(appearance.nameColor)
    val background = Color.Black.copy(alpha = appearance.backgroundOpacity.coerceIn(0, 100) / 100f)

    Column(
        Modifier
            .align(alignment)
            .padding(24.dp)
            .width(width)
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .padding(10.dp),
    ) {
        if (lines.isEmpty()) {
            Text(
                tx(Res.string.wct_waiting_for_chat),
                color = textColor.copy(alpha = 0.6f),
                fontSize = fontSize,
            )
        }
        lines.takeLast(visibleLines).forEach { line ->
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = nameColor, fontWeight = FontWeight.SemiBold)) {
                        append(line.author)
                    }
                    append("  ")
                    withStyle(SpanStyle(color = textColor)) {
                        append(line.message)
                    }
                },
                fontSize = fontSize,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
internal fun NuTubeChatSettingsPanel(
    appearance: NuTubeChatAppearance,
    onChange: (NuTubeChatAppearance) -> Unit,
    onClose: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xEB14161D),
            contentColor = Color.White,
            shadowElevation = 8.dp,
            modifier = Modifier.width(320.dp),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(tx(Res.string.wct_live_chat), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    tx(Res.string.wct_changes_apply_immediately),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFB0B6C0),
                )
                HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                ChatSettingRow(tx(Res.string.wct_position), chatPositionLabel(appearance.position)) {
                    onChange(appearance.copy(position = nextChatPosition(appearance.position)))
                }
                ChatSettingRow(tx(Res.string.wct_size), chatSizeLabel(appearance.size)) {
                    onChange(appearance.copy(size = nextChatSize(appearance.size)))
                }
                ChatSettingRow(tx(Res.string.wct_text_colour), chatColorLabel(appearance.textColor)) {
                    onChange(appearance.copy(textColor = nextChatColor(appearance.textColor)))
                }
                ChatSettingRow(tx(Res.string.wct_name_colour), chatColorLabel(appearance.nameColor)) {
                    onChange(appearance.copy(nameColor = nextChatColor(appearance.nameColor)))
                }
                ChatSettingRow(tx(Res.string.wct_background), "${appearance.backgroundOpacity}%") {
                    onChange(appearance.copy(backgroundOpacity = nextChatOpacity(appearance.backgroundOpacity)))
                }
                Spacer(Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = onClose, shape = RoundedCornerShape(10.dp)) {
                        Text(tx(Res.string.wct_done))
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatSettingRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Color.White)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF87DCFB), fontWeight = FontWeight.Medium)
    }
}
