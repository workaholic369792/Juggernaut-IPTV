package com.juggernaut.iptv.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

object LogoLoader {
    private val cache = LruCache<String, Bitmap>(80)
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    fun load(url: String?, iv: ImageView, onDone: (Boolean) -> Unit = {}) {
        if (url.isNullOrBlank()) { onDone(false); return }
        iv.tag = url
        val cached = cache.get(url)
        if (cached != null) { iv.setImageBitmap(cached); onDone(true); return }
        Thread {
            try {
                val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@Thread
                    val bmp = resp.body?.byteStream()?.use { BitmapFactory.decodeStream(it) }
                    if (bmp != null) {
                        cache.put(url, bmp)
                        iv.post {
                            if (iv.tag == url) { iv.setImageBitmap(bmp); onDone(true) }
                        }
                    }
                }
            } catch (_: Throwable) { }
        }.start()
    }
}
