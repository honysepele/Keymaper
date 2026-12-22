package com.keymaper.app

import android.content.Context
import android.content.SharedPreferences
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

const val MOUSE_LEFT = -1001
const val MOUSE_RIGHT = -1002
const val MOUSE_MIDDLE = -1003

enum class MapType { TAP, HOLD, STICK, LOOK, CURSOR_TOGGLE, CURSOR_CLICK }

data class Mapping(
    val id: String,
    val type: MapType,
    val key: Int,
    val x: Float,
    val y: Float,
    val radius: Float = 0.12f,
    val name: String = ""
)

data class Game(val pkg: String, val name: String)
data class MappingPreset(val name: String, val mappings: List<Mapping>)

fun keyLabel(code: Int): String = when (code) {
    MOUSE_LEFT -> "M1"
    MOUSE_RIGHT -> "M2"
    MOUSE_MIDDLE -> "M3"
    else -> KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").removePrefix("BUTTON_").take(6)
}

object Store {
    private fun p(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences("keymaper", Context.MODE_PRIVATE)

    fun games(c: Context): List<Game> {
        val a = JSONArray(p(c).getString("games", "[]"))
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Game(o.getString("pkg"), o.getString("name"))
        }
    }

    fun saveGames(c: Context, list: List<Game>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("pkg", it.pkg).put("name", it.name)) }
        p(c).edit().putString("games", a.toString()).apply()
    }

    private fun mk(pkg: String, land: Boolean) = "map_${pkg}_${if (land) "l" else "p"}"

    fun mappings(c: Context, pkg: String, land: Boolean): List<Mapping> {
        val a = JSONArray(p(c).getString(mk(pkg, land), "[]"))
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Mapping(
                o.getString("id"),
                MapType.valueOf(o.getString("t")),
                o.getInt("k"),
                o.getDouble("x").toFloat(),
                o.getDouble("y").toFloat(),
                o.optDouble("r", 0.12).toFloat(),
                o.optString("n", "")
            )
        }
    }

    fun saveMappings(c: Context, pkg: String, land: Boolean, list: List<Mapping>) {
        val a = JSONArray()
        list.forEach {
            a.put(
                JSONObject().put("id", it.id).put("t", it.type.name).put("k", it.key)
                    .put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("r", it.radius.toDouble()).put("n", it.name)
            )
        }
        p(c).edit().putString(mk(pkg, land), a.toString()).apply()
    }

    private fun encodeMappings(list: List<Mapping>): JSONArray {
        val a = JSONArray()
        list.forEach {
            a.put(JSONObject().put("id", it.id).put("t", it.type.name).put("k", it.key)
                .put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("r", it.radius.toDouble()).put("n", it.name))
        }
        return a
    }

    private fun decodeMappings(a: JSONArray): List<Mapping> =
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Mapping(o.getString("id"), MapType.valueOf(o.getString("t")), o.getInt("k"),
                o.getDouble("x").toFloat(), o.getDouble("y").toFloat(),
                o.optDouble("r", 0.12).toFloat(), o.optString("n", ""))
        }

    fun presets(c: Context): List<MappingPreset> {
        val raw = p(c).getString("mapping_presets", "[]") ?: "[]"
        val a = runCatching { JSONArray(raw) }.getOrElse { return emptyList() }
        return (0 until a.length()).mapNotNull { i ->
            runCatching {
                val o = a.getJSONObject(i)
                val name = o.getString("name").trim()
                if (name.isEmpty()) return@runCatching null
                MappingPreset(name, decodeMappings(o.getJSONArray("items")))
            }.getOrNull()
        }
    }

    fun savePreset(c: Context, name: String, mappings: List<Mapping>) {
        val all = presets(c).filterNot { it.name.equals(name, true) }.toMutableList()
        all.add(MappingPreset(name, mappings))
        val a = JSONArray()
        all.forEach { a.put(JSONObject().put("name", it.name).put("items", encodeMappings(it.mappings))) }
        p(c).edit().putString("mapping_presets", a.toString()).apply()
    }

    fun deletePreset(c: Context, name: String) {
        val a = JSONArray()
        presets(c).filterNot { it.name == name }.forEach {
            a.put(JSONObject().put("name", it.name).put("items", encodeMappings(it.mappings)))
        }
        p(c).edit().putString("mapping_presets", a.toString()).apply()
    }

    fun applyPreset(c: Context, pkg: String, land: Boolean, preset: MappingPreset): List<Mapping> {
        val copied = preset.mappings.map { it.copy(id = java.util.UUID.randomUUID().toString()) }
        saveMappings(c, pkg, land, copied)
        return copied
    }

    fun exportPreset(preset: MappingPreset): String =
        JSONObject()
            .put("format", "keymaper-preset")
            .put("version", 1)
            .put("name", preset.name)
            .put("items", encodeMappings(preset.mappings))
            .toString(2)

    fun importPreset(c: Context, json: String): String {
        val root = JSONObject(json)
        require(root.optString("format") == "keymaper-preset") { "Format file bukan preset Keymaper" }
        require(root.optInt("version", 0) == 1) { "Versi preset tidak didukung" }
        val originalName = root.getString("name").trim()
        require(originalName.isNotBlank()) { "Nama preset kosong" }
        val items = decodeMappings(root.getJSONArray("items"))
        require(items.isNotEmpty()) { "Preset tidak memiliki mapping" }
        items.forEach {
            require(it.x in 0f..1f && it.y in 0f..1f && it.radius > 0f && it.radius <= 1f) {
                "Posisi atau ukuran mapping tidak valid"
            }
        }
        val existing = presets(c).map { it.name.lowercase() }.toSet()
        var name = originalName
        var suffix = 2
        while (name.lowercase() in existing) {
            name = "$originalName ($suffix)"
            suffix++
        }
        savePreset(c, name, items.map { it.copy(id = java.util.UUID.randomUUID().toString()) })
        return name
    }

    fun cursorPath(c: Context, kind: Int): String? =
        p(c).getString("cursor_$kind", null)?.takeIf { File(it).exists() }

    fun setCursorPath(c: Context, kind: Int, path: String?) {
        p(c).edit().apply { if (path == null) remove("cursor_$kind") else putString("cursor_$kind", path) }.apply()
    }

    fun cursorSize(c: Context) = p(c).getFloat("csize", 36f)
    fun setCursorSize(c: Context, v: Float) = p(c).edit().putFloat("csize", v).apply()
    fun cursorSpeed(c: Context) = p(c).getFloat("cspeed", 7f)
    fun setCursorSpeed(c: Context, v: Float) = p(c).edit().putFloat("cspeed", v).apply()
    fun lookSpeed(c: Context) = p(c).getFloat("look_speed", 1f)
    fun setLookSpeed(c: Context, v: Float) = p(c).edit().putFloat("look_speed", v.coerceIn(0.5f, 3f)).apply()
    fun mouseArrow(c: Context) = p(c).getBoolean("mouse_arrow", true)
    fun setMouseArrow(c: Context, v: Boolean) = p(c).edit().putBoolean("mouse_arrow", v).apply()

    fun focusInput(c: Context) = p(c).getBoolean("focus_input", true)
    fun setFocusInput(c: Context, v: Boolean) = p(c).edit().putBoolean("focus_input", v).apply()

    fun showAnalog(c: Context) = p(c).getBoolean("show_analog", true)
    fun setShowAnalog(c: Context, v: Boolean) = p(c).edit().putBoolean("show_analog", v).apply()

    fun showMarkers(c: Context) = p(c).getBoolean("show_markers", true)
    fun setShowMarkers(c: Context, v: Boolean) = p(c).edit().putBoolean("show_markers", v).apply()
    fun showLegend(c: Context) = p(c).getBoolean("show_legend", true)
    fun setShowLegend(c: Context, v: Boolean) = p(c).edit().putBoolean("show_legend", v).apply()

    fun opacity(c: Context) = p(c).getFloat("opacity", 0.6f)
    fun setOpacity(c: Context, v: Float) = p(c).edit().putFloat("opacity", v).apply()
    fun size(c: Context) = p(c).getFloat("size", 26f)
    fun setSize(c: Context, v: Float) = p(c).edit().putFloat("size", v).apply()
}
