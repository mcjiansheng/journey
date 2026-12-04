package wang.jscloud.journey

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.net.URI
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

object BoardAssetCache {
    private val memory =
        object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
        }

    fun getBitmap(key: String): Bitmap? = memory.get(key)

    fun putBitmap(key: String, bitmap: Bitmap) {
        memory.put(key, bitmap)
    }

    fun buildAssetUrl(
        baseUrl: String,
        tripId: String,
        assetId: String,
        src: String,
        variant: String,
    ): String? {
        val root = baseUrl.trimEnd('/')
        if (assetId.isNotBlank() && tripId.isNotBlank()) {
            return "$root/api/trips/${JourneyApi.encode(tripId)}/assets/${JourneyApi.encode(assetId)}?variant=${JourneyApi.encode(variant)}"
        }
        val raw = src.trim()
        if (raw.isEmpty()) return null
        if (raw.startsWith("/")) return "$root$raw"
        return safePlaceUrl(raw).takeIf { it.isNotEmpty() }
    }

    private fun originOf(baseUrl: String): String =
        runCatching {
            val uri = URI(baseUrl)
            "${uri.scheme}://${uri.authority}"
        }.getOrDefault(baseUrl)

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun cacheFile(context: Context, url: String): File {
        val dir = File(context.cacheDir, "board-assets").apply { mkdirs() }
        return File(dir, sha256(url))
    }

    suspend fun fetchToDisk(
        context: Context,
        client: OkHttpClient,
        baseUrl: String,
        url: String,
        fallbackFullUrl: String? = null,
    ): File? =
        withContext(Dispatchers.IO) {
            val direct = fetchOne(context, client, baseUrl, url)
            if (direct != null) return@withContext direct
            if (fallbackFullUrl != null && fallbackFullUrl != url) {
                return@withContext fetchOne(context, client, baseUrl, fallbackFullUrl)
            }
            null
        }

    private fun fetchOne(
        context: Context,
        client: OkHttpClient,
        baseUrl: String,
        url: String,
    ): File? {
        val target = cacheFile(context, url)
        if (target.exists() && target.length() > 0L) return target
        return runCatching {
            val req =
                Request.Builder()
                    .url(url)
                    .header("Origin", originOf(baseUrl))
                    .build()
            client.newCall(req).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val bytes = response.body?.bytes() ?: return@runCatching null
                if (bytes.isEmpty()) return@runCatching null
                val tmp = File(target.parentFile, "${target.name}.tmp")
                tmp.writeBytes(bytes)
                try {
                    Files.move(
                        tmp.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                target
            }
        }.getOrNull()
    }

    fun decodeStaticBitmap(file: File, cacheKey: String): Bitmap? {
        getBitmap(cacheKey)?.let { return it }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val maxSide = 2048
        while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        putBitmap(cacheKey, decoded)
        return decoded
    }
}

private sealed interface DecodedBoardMedia {
    data object Loading : DecodedBoardMedia
    data object Failed : DecodedBoardMedia
    data class Static(val bitmap: ImageBitmap) : DecodedBoardMedia
    data class Animated(val drawable: Drawable) : DecodedBoardMedia
}

@RequiresApi(Build.VERSION_CODES.P)
private fun decodeAnimatedDrawableP(file: File): Drawable? =
    runCatching {
        val source = ImageDecoder.createSource(file)
        ImageDecoder.decodeDrawable(source)
    }.getOrNull()

@RequiresApi(Build.VERSION_CODES.P)
@Composable
private fun AnimatedDrawableView(
    drawable: Drawable,
    oneShot: Boolean,
    contentScale: ContentScale,
    onOneShotComplete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val handler = remember { Handler(Looper.getMainLooper()) }
    var frameTick by remember(drawable) { mutableIntStateOf(0) }
    val latestComplete by rememberUpdatedState(onOneShotComplete)
    val decodedRepeatCount =
        remember(drawable) {
            if (drawable is AnimatedImageDrawable) drawable.repeatCount
            else AnimatedImageDrawable.REPEAT_INFINITE
        }

    DisposableEffect(drawable, oneShot) {
        val callback =
            object : Drawable.Callback {
                override fun invalidateDrawable(who: Drawable) {
                    if (Looper.myLooper() == Looper.getMainLooper()) {
                        frameTick++
                    } else {
                        handler.post { frameTick++ }
                    }
                }

                override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
                    handler.postAtTime(what, who, `when`)
                }

                override fun unscheduleDrawable(who: Drawable, what: Runnable) {
                    handler.removeCallbacks(what, who)
                }
            }

        var animCallback: Animatable2.AnimationCallback? = null
        drawable.callback = callback
        val w = drawable.intrinsicWidth.coerceAtLeast(1)
        val h = drawable.intrinsicHeight.coerceAtLeast(1)
        drawable.setBounds(0, 0, w, h)

        if (drawable is AnimatedImageDrawable) {
            val targetRepeat = resolveGifRepeatCount(decodedRepeatCount, oneShot)
            if (drawable.repeatCount != targetRepeat) {
                drawable.repeatCount = targetRepeat
            }
            if (oneShot) {
                val cb =
                    object : Animatable2.AnimationCallback() {
                        override fun onAnimationEnd(d: Drawable?) {
                            latestComplete()
                        }
                    }
                animCallback = cb
                drawable.registerAnimationCallback(cb)
            }
            drawable.start()
        }

        onDispose {
            if (drawable is AnimatedImageDrawable) {
                drawable.stop()
                animCallback?.let { drawable.unregisterAnimationCallback(it) }
            }
            handler.removeCallbacksAndMessages(drawable)
            drawable.callback = null
        }
    }

    Canvas(modifier = modifier.clipToBounds()) {
        // Read frameTick inside draw scope so Compose redraws on every animated GIF frame.
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick
        val iw = drawable.intrinsicWidth.coerceAtLeast(1).toFloat()
        val ih = drawable.intrinsicHeight.coerceAtLeast(1).toFloat()
        drawable.setBounds(0, 0, iw.toInt(), ih.toInt())

        val sx = size.width / iw
        val sy = size.height / ih
        val scale =
            if (contentScale == ContentScale.Fit) min(sx, sy) else max(sx, sy)
        val dw = iw * scale
        val dh = ih * scale
        val dx = (size.width - dw) / 2f
        val dy = (size.height - dh) / 2f

        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            native.save()
            native.translate(dx, dy)
            native.scale(scale, scale)
            drawable.draw(native)
            native.restore()
        }
    }
}

/**
 * Loads and renders a board image or animated GIF asset from `/api/trips/:id/assets/:assetId`.
 * Automatically selects `thumb` or `full`, animates GIFs with system `ImageDecoder` /
 * `AnimatedImageDrawable` on API 28+ (falling back to static first frame on API 26–27), and
 * respects `reducedMotion` by showing a thumb + play button for single-loop playback.
 */
@Composable
fun BoardAssetImage(
    store: JourneyStore,
    tripId: String,
    assetId: String,
    src: String,
    variant: String,
    isGif: Boolean,
    playAnimated: Boolean,
    oneShot: Boolean,
    reducedMotion: Boolean,
    onManualPlay: () -> Unit,
    onOneShotComplete: () -> Unit,
    contentScale: ContentScale,
    showPlayButton: Boolean = reducedMotion,
    playButtonTag: String? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val palette = LocalJourneyPalette.current
    var attempt by remember { mutableIntStateOf(0) }
    var media by remember { mutableStateOf<DecodedBoardMedia>(DecodedBoardMedia.Loading) }

    val primaryUrl =
        remember(store.api.baseUrl, tripId, assetId, src, variant) {
            BoardAssetCache.buildAssetUrl(store.api.baseUrl, tripId, assetId, src, variant)
        }
    val fullUrl =
        remember(store.api.baseUrl, tripId, assetId, src) {
            BoardAssetCache.buildAssetUrl(store.api.baseUrl, tripId, assetId, src, "full")
        }

    LaunchedEffect(primaryUrl, fullUrl, isGif, playAnimated, attempt) {
        if (primaryUrl == null) {
            media = DecodedBoardMedia.Failed
            return@LaunchedEffect
        }
        if (media !is DecodedBoardMedia.Static && media !is DecodedBoardMedia.Animated) {
            media = DecodedBoardMedia.Loading
        }
        val file =
            BoardAssetCache.fetchToDisk(
                context = context,
                client = store.api.client,
                baseUrl = store.api.baseUrl,
                url = primaryUrl,
                fallbackFullUrl = if (variant == "thumb") fullUrl else null,
            )
        if (file == null) {
            media = DecodedBoardMedia.Failed
            return@LaunchedEffect
        }
        val nextMedia =
            withContext(Dispatchers.IO) {
                if (isGif && playAnimated && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val drawable = decodeAnimatedDrawableP(file)
                    if (drawable is AnimatedImageDrawable) {
                        DecodedBoardMedia.Animated(drawable)
                    } else {
                        val bmp = BoardAssetCache.decodeStaticBitmap(file, primaryUrl)
                        if (bmp != null) DecodedBoardMedia.Static(bmp.asImageBitmap())
                        else DecodedBoardMedia.Failed
                    }
                } else {
                    val bmp = BoardAssetCache.decodeStaticBitmap(file, primaryUrl)
                    if (bmp != null) DecodedBoardMedia.Static(bmp.asImageBitmap())
                    else DecodedBoardMedia.Failed
                }
            }
        media = nextMedia
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        when (val current = media) {
            DecodedBoardMedia.Loading -> {
                Box(
                    Modifier.fillMaxSize().background(palette.elevated.copy(alpha = 0.6f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                        color = palette.primary,
                    )
                }
            }
            DecodedBoardMedia.Failed -> {
                Column(
                    Modifier.fillMaxSize().background(palette.elevated).padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("图片未能载入", fontSize = 12.sp, color = palette.muted)
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { attempt++ },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Text("重试", fontSize = 12.sp)
                    }
                }
            }
            is DecodedBoardMedia.Static -> {
                androidx.compose.foundation.Image(
                    bitmap = current.bitmap,
                    contentDescription = null,
                    contentScale = contentScale,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            is DecodedBoardMedia.Animated -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    AnimatedDrawableView(
                        drawable = current.drawable,
                        oneShot = oneShot,
                        contentScale = contentScale,
                        onOneShotComplete = onOneShotComplete,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        if (isGif && !playAnimated && media !is DecodedBoardMedia.Failed) {
            Box(
                Modifier.align(Alignment.TopStart)
                    .padding(6.dp)
                    .background(Color(0x99000000), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text("GIF", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            if (reducedMotion && showPlayButton) {
                Box(
                    Modifier.size(36.dp)
                        .background(Color(0x99000000), CircleShape)
                        .clickable(onClick = onManualPlay)
                        .then(if (playButtonTag != null) Modifier.semantics { testTag = playButtonTag } else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.PlayArrow,
                        contentDescription = "播放动图",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}
