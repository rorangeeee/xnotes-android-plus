package com.xnotes.platform

import com.xnotes.canvas.NoteViewOverrides
import com.xnotes.core.infinite.Waypoint
import org.json.JSONObject

/**
 * Remembers each note's last view — zoom, scroll and its View-menu overrides — keyed by
 * document identity, so a note in the granted folder reopens exactly where (and how) the
 * user left it. Held in memory and mirrored to a small JSON file ([JsonStore.viewStates]);
 * [clear]ed when the user forgets the folder, since the keys are only meaningful for that
 * folder's documents.
 */
class ViewStateStore(private val store: JsonStore) {

    class View(val zoom: Double, val scrollX: Double, val scrollY: Double, val overrides: NoteViewOverrides)

    private val views: MutableMap<String, View> = HashMap()
    private val canvasViews: MutableMap<String, Waypoint> = HashMap()

    init {
        load()
    }

    private fun load() {
        val o = store.read()
        for (key in o.keys()) {
            val e = o.optJSONObject(key) ?: continue
            if (e.has("canvas_zoom")) {
                val cx = e.optDouble("canvas_cx", 0.0)
                val cy = e.optDouble("canvas_cy", 0.0)
                val z = e.optDouble("canvas_zoom", 0.0)
                if (cx.isFinite() && cy.isFinite() && z.isFinite() && z > 0.0) {
                    canvasViews[key] = Waypoint("", cx, cy, z)
                }
            }
            if (e.has("zoom") || !e.has("canvas_zoom")) {
                views[key] = View(
                    e.optDouble("zoom", 0.0),
                    e.optDouble("scrollX", 0.0),
                    e.optDouble("scrollY", 0.0),
                    ViewOverridesJson.readNote(e),
                )
            }
        }
    }

    @Synchronized
    fun get(key: String): View? = views[key]

    @Synchronized
    fun put(key: String, zoom: Double, scrollX: Double, scrollY: Double, overrides: NoteViewOverrides) {
        views[key] = View(zoom, scrollX, scrollY, overrides)
        store.write(toJson())
    }

    @Synchronized
    fun getCanvas(key: String): Waypoint? = canvasViews[key]

    @Synchronized
    fun putCanvas(key: String, view: Waypoint) {
        if (!view.cx.isFinite() || !view.cy.isFinite() || !view.zoom.isFinite() || view.zoom <= 0.0) return
        canvasViews[key] = Waypoint("", view.cx, view.cy, view.zoom)
        store.write(toJson())
    }

    /** Forget one note's or canvas's remembered view (e.g. when its file is deleted). */
    @Synchronized
    fun remove(key: String) {
        val removed = (views.remove(key) != null) or (canvasViews.remove(key) != null)
        if (removed) store.write(toJson())
    }

    /** Forget the remembered view for every note or canvas whose key matches [predicate] — a deleted file, or a deleted folder's whole subtree. */
    @Synchronized
    fun removeMatching(predicate: (String) -> Boolean) {
        val removed = views.keys.removeAll(predicate) or canvasViews.keys.removeAll(predicate)
        if (removed) store.write(toJson())
    }

    /** Carry remembered views across a rename or move that changed the document id, a folder's descendants included. */
    @Synchronized
    fun rekeyTree(from: String, to: String) {
        val viewMoves = views.keys.mapNotNull { k -> com.xnotes.core.util.DocKeys.moved(k, from, to)?.let { k to it } }
        val canvasMoves = canvasViews.keys.mapNotNull { k -> com.xnotes.core.util.DocKeys.moved(k, from, to)?.let { k to it } }
        if (viewMoves.isEmpty() && canvasMoves.isEmpty()) return
        val values = viewMoves.map { (old, _) -> views.remove(old) }
        viewMoves.forEachIndexed { i, (_, new) -> values[i]?.let { views[new] = it } }
        val canvasValues = canvasMoves.map { (old, _) -> canvasViews.remove(old) }
        canvasMoves.forEachIndexed { i, (_, new) -> canvasValues[i]?.let { canvasViews[new] = it } }
        store.write(toJson())
    }

    /** Forget every remembered view (e.g. when the granted folder is released). */
    @Synchronized
    fun clear() {
        views.clear()
        canvasViews.clear()
        store.write(JSONObject())
    }

    private fun toJson(): JSONObject {
        val o = JSONObject()
        for ((k, v) in views) {
            val e = JSONObject().put("zoom", v.zoom).put("scrollX", v.scrollX).put("scrollY", v.scrollY)
            o.put(k, ViewOverridesJson.writeNote(e, v.overrides))
        }
        for ((k, v) in canvasViews) {
            val e = o.optJSONObject(k) ?: JSONObject()
            e.put("canvas_cx", v.cx).put("canvas_cy", v.cy).put("canvas_zoom", v.zoom)
            o.put(k, e)
        }
        return o
    }
}
