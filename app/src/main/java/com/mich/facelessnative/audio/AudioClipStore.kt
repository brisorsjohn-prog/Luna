package com.mich.facelessnative.audio

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Independent non-destructive audio clips. Visual scene JSON/timing is never mutated by these edits. */
data class AudioClip(
    val id:String, val name:String, val path:String, val track:String,
    val start:Double, val sourceIn:Double, val duration:Double,
    val gain:Double=1.0, val speed:Double=1.0, val muted:Boolean=false,
    val effects:List<String> = emptyList(), val fadeIn:Double=0.0, val fadeOut:Double=0.0
) {
    val end get() = start + duration / speed.coerceAtLeast(.05)
    fun json()=JSONObject().put("id",id).put("name",name).put("path",path).put("track",track)
        .put("start",start).put("sourceIn",sourceIn).put("duration",duration).put("gain",gain)
        .put("speed",speed).put("muted",muted).put("effects",JSONArray(effects)).put("fadeIn",fadeIn).put("fadeOut",fadeOut)
    companion object {
        fun parse(o:JSONObject)=AudioClip(o.optString("id"),o.optString("name"),o.optString("path"),
            o.optString("track","Voice"),o.optDouble("start"),o.optDouble("sourceIn"),
            o.optDouble("duration"),o.optDouble("gain",1.0),o.optDouble("speed",1.0),
            o.optBoolean("muted"),(0 until o.optJSONArray("effects").let { it?.length() ?: 0 }).mapNotNull { o.optJSONArray("effects")?.optString(it) },o.optDouble("fadeIn",0.0),o.optDouble("fadeOut",0.0))
    }
}
object AudioClipStore {
    private const val PREF="lumen_multitrack_audio_v1"
    fun all(c:Context):MutableList<AudioClip> = runCatching {
        val a=JSONArray(c.getSharedPreferences(PREF,0).getString("clips","[]"))
        MutableList(a.length()){AudioClip.parse(a.getJSONObject(it))}
    }.getOrDefault(mutableListOf())
    fun save(c:Context, clips:List<AudioClip>) {
        c.getSharedPreferences(PREF,0).edit().putString("clips",JSONArray().also { a->clips.forEach { a.put(it.json()) } }.toString()).apply()
    }
    fun add(c:Context, clip:AudioClip) { val a=all(c); a.add(clip); save(c,a) }
    fun update(c:Context, clip:AudioClip) { save(c,all(c).map { if(it.id==clip.id) clip else it }) }
    fun delete(c:Context,id:String) {
        val a=all(c); val removed=a.filter { it.id==id }; val kept=a.filterNot { it.id==id }
        save(c,kept)
        // Split clips share the same source file. Delete media only after the last reference is gone.
        removed.map { it.path }.distinct().filter { path -> kept.none { it.path==path } }.forEach { path ->
            runCatching {
                val f=File(path)
                if (f.canonicalPath.startsWith(c.filesDir.canonicalPath + File.separator)) f.delete()
            }
        }
    }
    /** Split is a metadata-only edit: source media remains untouched. */
    fun split(c:Context,id:String,atTimeline:Double):Boolean {
        val a=all(c); val i=a.indexOfFirst { it.id==id }; if(i<0)return false
        val x=a[i]; val local=(atTimeline-x.start)*x.speed
        if(local<.08 || local>x.duration-.08)return false
        val left=x.copy(duration=local)
        val right=x.copy(id=java.util.UUID.randomUUID().toString(),name=x.name+" (split)",start=atTimeline,
            sourceIn=x.sourceIn+local,duration=x.duration-local)
        a[i]=left; a.add(i+1,right); save(c,a); return true
    }
    fun trim(c:Context,id:String,newSourceIn:Double,newDuration:Double):Boolean {
        val a=all(c); val i=a.indexOfFirst { it.id==id }; if(i<0||newDuration<.05)return false
        val sourceIn=newSourceIn.coerceAtLeast(0.0)
        a[i]=a[i].copy(sourceIn=sourceIn,duration=newDuration.coerceAtLeast(.05)); save(c,a); return true
    }
}
