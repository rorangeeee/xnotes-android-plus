package com.xnotes.platform

import com.xnotes.canvas.NoteViewOverrides
import com.xnotes.canvas.ViewOverrides
import com.xnotes.canvas.ViewSettings
import com.xnotes.canvas.ViewingMode
import com.xnotes.core.infinite.Waypoint
import com.xnotes.core.model.Rgba
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ViewStateStoreTest {

    private fun store(): JsonStore =
        JsonStore(File(Files.createTempDirectory("xnotes-views").toFile(), "view_states.json"))

    @Test fun roundTripsViewAndOverrides() {
        val json = store()
        val vo = ViewOverrides(
            mode = ViewingMode.DOUBLE,
            verticalScroll = false,
            contrast = 150,
            invert = 100,
            brightness = 60,
            sepia = 10,
            multiply = Rgba(255, 240, 160),
            screen = Rgba(20, 40, 80),
            keepImages = true,
            rotation = 90,
            scrollbar = true,
            freeMovement = true,
        )
        val note = NoteViewOverrides().with(dark = true, vo).with(dark = false, vo.copy(invert = 0, sepia = 40, multiply = null))
        ViewStateStore(json).put("auth|doc1", 1.5, 12.0, 34.0, note)

        val v = ViewStateStore(json).get("auth|doc1")!!
        assertEquals(1.5, v.zoom, 1e-9)
        assertEquals(12.0, v.scrollX, 1e-9)
        assertEquals(34.0, v.scrollY, 1e-9)
        assertEquals(note, v.overrides)
    }

    @Test fun legacyEntryWithoutOverridesInheritsEverything() {
        val json = store()
        // An entry written before the View menu existed: zoom/scroll only.
        json.write(JSONObject().put("auth|old", JSONObject().put("zoom", 2.0).put("scrollX", 5.0).put("scrollY", 7.0)))

        val v = ViewStateStore(json).get("auth|old")!!
        assertEquals(2.0, v.zoom, 1e-9)
        assertEquals(NoteViewOverrides(), v.overrides)
        assertNull(v.overrides.dark.invert) // every field inherits the global defaults
    }

    @Test fun perNoteEraEntryLoadsItsFieldsAsOverrides() {
        val json = store()
        // An entry from when settings were per-note only: explicitly-written fields
        // (non-defaults back then) must survive as overrides.
        json.write(
            JSONObject().put(
                "auth|v1",
                JSONObject().put("zoom", 1.0).put("scrollX", 0.0).put("scrollY", 0.0)
                    .put("invert", 100).put("rotation", 180),
            ),
        )

        val note = ViewStateStore(json).get("auth|v1")!!.overrides
        val vo = note.dark
        assertEquals(100, vo.invert)
        assertEquals(180, vo.rotation)
        assertNull(vo.contrast)
        assertNull(vo.mode)
        // Resolved against defaults, the overrides shadow just those two fields.
        val resolved = vo.resolve(ViewSettings(contrast = 130))
        assertEquals(100, resolved.invert)
        assertEquals(180, resolved.rotation)
        assertEquals(130, resolved.contrast)
        // Filters saved before they were per theme are the dark theme's; the layout is both themes'.
        assertNull(note.light.invert)
        assertEquals(180, note.light.rotation)
    }

    @Test fun filtersSetInOneThemeLeaveTheOtherOnItsDefaults() {
        val dark = NoteViewOverrides().with(dark = true, ViewOverrides(invert = 100, rotation = 90))
        assertNull(dark.light.invert)
        assertEquals(90, dark.light.rotation)
        val both = dark.with(dark = false, dark.light.copy(sepia = 30, mode = ViewingMode.DOUBLE))
        assertEquals(100, both.dark.invert)
        assertNull(both.dark.sepia)
        assertEquals(ViewingMode.DOUBLE, both.dark.mode)
        assertEquals(30, both.light.sepia)
        assertNull(both.light.invert)

        // Older versions read the top-level keys, which hold the dark set.
        val json = store()
        ViewStateStore(json).put("auth|doc", 1.0, 0.0, 0.0, both)
        val entry = json.read().getJSONObject("auth|doc")
        assertEquals(100, entry.getInt("invert"))
        assertFalse(entry.has("sepia"))
        assertEquals(setOf("sepia"), entry.getJSONObject("light").keys().asSequence().toSet())
        assertEquals(both, ViewStateStore(json).get("auth|doc")!!.overrides)
    }

    @Test fun inheritedFieldsAreOmittedFromJson() {
        val json = store()
        ViewStateStore(json).put("auth|doc", 1.0, 0.0, 0.0, NoteViewOverrides())
        val entry = json.read().getJSONObject("auth|doc")
        assertEquals(setOf("zoom", "scrollX", "scrollY"), entry.keys().asSequence().toSet())
    }

    @Test fun canvasViewRoundTripsAndCoexistsWithNotes() {
        val json = store()
        val store = ViewStateStore(json)
        val wp = Waypoint("ignored", 125.5, -340.25, 2.25)
        store.put("auth|note1", 1.2, 10.0, 20.0, NoteViewOverrides())
        store.putCanvas("auth|folder/canvas1", wp)

        val reloaded = ViewStateStore(json)
        val note = reloaded.get("auth|note1")!!
        assertEquals(1.2, note.zoom, 1e-9)
        assertNull(reloaded.getCanvas("auth|note1"))
        assertNull(reloaded.get("auth|folder/canvas1"))
        val canvas = reloaded.getCanvas("auth|folder/canvas1")!!
        assertEquals(125.5, canvas.cx, 1e-9)
        assertEquals(-340.25, canvas.cy, 1e-9)
        assertEquals(2.25, canvas.zoom, 1e-9)

        // Invalid / non-positive zoom is ignored.
        reloaded.putCanvas("auth|bad1", Waypoint("", 1.0, 2.0, 0.0))
        reloaded.putCanvas("auth|bad2", Waypoint("", Double.NaN, 2.0, 1.0))
        assertNull(ViewStateStore(json).getCanvas("auth|bad1"))
        assertNull(ViewStateStore(json).getCanvas("auth|bad2"))

        // rekeyTree carries canvas entries.
        reloaded.rekeyTree("auth|folder", "auth|renamed")
        assertNull(reloaded.getCanvas("auth|folder/canvas1"))
        assertEquals(2.25, ViewStateStore(json).getCanvas("auth|renamed/canvas1")!!.zoom, 1e-9)

        // removeMatching and remove clear canvas entries.
        reloaded.putCanvas("auth|folder2/c2", Waypoint("", 5.0, 6.0, 1.5))
        reloaded.removeMatching { it.startsWith("auth|folder2/") }
        assertNull(ViewStateStore(json).getCanvas("auth|folder2/c2"))

        reloaded.remove("auth|renamed/canvas1")
        assertNull(ViewStateStore(json).getCanvas("auth|renamed/canvas1"))
        assertEquals(1.2, ViewStateStore(json).get("auth|note1")!!.zoom, 1e-9)

        // clear wipes both notes and canvases.
        reloaded.putCanvas("auth|c3", Waypoint("", 1.0, 1.0, 1.0))
        reloaded.clear()
        val empty = ViewStateStore(json)
        assertNull(empty.get("auth|note1"))
        assertNull(empty.getCanvas("auth|c3"))
    }
}
