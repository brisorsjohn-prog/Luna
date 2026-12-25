package com.mich.facelessnative

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import com.mich.facelessnative.engine.Fonts
import com.mich.facelessnative.engine.Frame
import com.mich.facelessnative.engine.Project
import com.mich.facelessnative.engine.Renderer
import com.mich.facelessnative.engine.ScriptGenerator
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Metadata entry for a saved project shown on the Projects Home Screen. */
data class SavedProjectEntry(
    val id: String,
    val name: String,
    val aspect: String,
    val sceneCount: Int,
    val durationSec: Double,
    val themeId: String,
    val updatedAtMs: Long,
    val file: File,
    val rawJson: String,
)

/** Local multi-project library stored inside app filesDir/projects/. */
class ProjectLibrary(private val context: Context) {
    private val dir = File(context.filesDir, "projects").apply { mkdirs() }
    private val legacyLatest = File(context.filesDir, "project/latest.json")
    private val thumbCache = HashMap<String, Bitmap>()

    /** Migrates any legacy single latest.json into the project library once. */
    fun migrateLegacyIfNeeded() {
        if (listFiles().isNotEmpty() || !legacyLatest.isFile) return
        runCatching {
            val raw = legacyLatest.readText()
            Project.fromJson(raw)
            saveNew(raw)
        }
    }

    private fun listFiles(): List<File> =
        dir.listFiles { f -> f.isFile && f.extension.equals("json", ignoreCase = true) }?.toList().orEmpty()

    fun list(): List<SavedProjectEntry> {
        migrateLegacyIfNeeded()
        return listFiles().mapNotNull { f ->
            runCatching {
                val raw = f.readText()
                val p = Project.fromJson(raw)
                SavedProjectEntry(
                    id = f.nameWithoutExtension,
                    name = p.name.ifBlank { "Untitled Project" },
                    aspect = p.aspect,
                    sceneCount = p.scenes.size,
                    durationSec = p.total,
                    themeId = p.themeId,
                    updatedAtMs = f.lastModified(),
                    file = f,
                    rawJson = raw,
                )
            }.getOrNull()
        }.sortedByDescending { it.updatedAtMs }
    }

    fun saveNew(rawJson: String): SavedProjectEntry {
        val id = "proj-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}"
        val file = File(dir, "$id.json")
        file.writeText(rawJson)
        thumbCache.remove(id)
        val p = Project.fromJson(rawJson)
        return SavedProjectEntry(id, p.name.ifBlank { "Untitled" }, p.aspect, p.scenes.size, p.total, p.themeId, file.lastModified(), file, rawJson)
    }

    fun update(id: String, rawJson: String) {
        val file = File(dir, "$id.json")
        file.writeText(rawJson)
        thumbCache.remove(id)
        // Also keep legacy latest.json updated for backward compatibility.
        runCatching { legacyLatest.apply { parentFile?.mkdirs() }.writeText(rawJson) }
    }

    fun duplicate(entry: SavedProjectEntry): SavedProjectEntry? = runCatching {
        val o = JSONObject(entry.rawJson)
        o.put("name", "${entry.name} (Copy)")
        saveNew(o.toString(2))
    }.getOrNull()

    fun delete(entry: SavedProjectEntry) {
        thumbCache.remove(entry.id)
        runCatching { entry.file.delete() }
    }

    fun ensureStarterIfEmpty() {
        migrateLegacyIfNeeded()
        if (listFiles().isEmpty()) {
            runCatching { saveNew(ScriptGenerator.exampleMetaphorProject().toString(2)) }
        }
    }

    fun thumbnailFor(entry: SavedProjectEntry, fonts: Fonts, width: Int = 540, height: Int = 304): Bitmap? {
        thumbCache[entry.id]?.let { if (!it.isRecycled) return it }
        return runCatching {
            val proj = Project.fromJson(entry.rawJson)
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val renderer = Renderer(fonts, fastPreview = true)
            val sampleTime = (proj.total * 0.25).coerceAtLeast(0.4)
            renderer.render(canvas, width, height, proj, sampleTime)
            thumbCache[entry.id] = bmp
            bmp
        }.getOrNull()
    }
}
