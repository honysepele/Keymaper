package com.keymaper.app

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.widget.ImageView
import androidx.core.content.ContextCompat
import java.io.File

fun loadCursorDrawable(c: Context, kind: Int): Drawable {
    val path = Store.cursorPath(c, kind)
    var d: Drawable? = null
    if (path != null) {
        d = runCatching {
            if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeDrawable(ImageDecoder.createSource(File(path)))
            else BitmapDrawable(c.resources, BitmapFactory.decodeFile(path))
        }.getOrNull()
    }
    return d ?: ContextCompat.getDrawable(c, if (kind == 1) R.drawable.cursor_pad else R.drawable.cursor_mouse)!!
}

fun applyCursor(iv: ImageView, kind: Int) {
    val d = loadCursorDrawable(iv.context, kind)
    iv.setImageDrawable(d)
    if (Build.VERSION.SDK_INT >= 28 && d is AnimatedImageDrawable) {
        d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
        d.start()
    }
}

fun importCursor(c: Context, uri: Uri, kind: Int): Boolean = runCatching {
    val f = File(c.filesDir, "cursor_${kind}_${System.currentTimeMillis()}")
    c.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
    Store.cursorPath(c, kind)?.let { File(it).delete() }
    Store.setCursorPath(c, kind, f.absolutePath)
    true
}.getOrDefault(false)
