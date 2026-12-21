package com.example

import com.example.core.annotation.AnnotationElement
import com.example.core.annotation.AnnotationEngine
import com.example.core.annotation.BrushStyle
import com.example.core.annotation.DrawingTool
import com.example.core.annotation.ToolGroup
import com.example.core.reliability.DevicePerformanceOptimizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnotationEngineTest {

    @Test
    fun undoRedoAndClearWorkPredictably() {
        val engine = AnnotationEngine(maxHistory = 5)
        assertFalse(engine.canUndo)
        assertFalse(engine.canRedo)

        val el1 = AnnotationElement(
            id = engine.allocateId(),
            tool = DrawingTool.RECT,
            style = BrushStyle(sizePx = 8f),
        )
        val el2 = AnnotationElement(
            id = engine.allocateId(),
            tool = DrawingTool.ARROW,
            style = BrushStyle(sizePx = 10f),
        )
        engine.addElement(el1)
        engine.addElement(el2)
        assertEquals(2, engine.elements.size)
        assertTrue(engine.canUndo)

        assertTrue(engine.undo())
        assertEquals(1, engine.elements.size)
        assertTrue(engine.canRedo)

        assertTrue(engine.redo())
        assertEquals(2, engine.elements.size)
        assertFalse(engine.canRedo)

        engine.clearAll()
        assertEquals(0, engine.elements.size)
        assertTrue(engine.canRestoreCleared)
        assertTrue(engine.restoreLastCleared())
        assertEquals(2, engine.elements.size)
        assertFalse(engine.canRestoreCleared)
    }

    @Test
    fun historyRemainsBoundedToPreventMemoryLeaks() {
        val engine = AnnotationEngine(maxHistory = 3)
        repeat(6) {
            engine.addElement(
                AnnotationElement(
                    id = engine.allocateId(),
                    tool = DrawingTool.NUMBERED_MARKER,
                    style = BrushStyle(),
                    stepNumber = engine.nextStep(),
                ),
            )
        }
        assertEquals(3, engine.elements.size)
        assertEquals(4, engine.elements.first().stepNumber)
        assertEquals(6, engine.elements.last().stepNumber)
    }

    @Test
    fun allTwentyToolsGroupedCleanly() {
        assertEquals(20, DrawingTool.entries.size)
        assertEquals(4, ToolGroup.entries.size)
        ToolGroup.entries.forEach { group ->
            assertTrue(
                "ToolGroup $group should have at least 1 tool",
                DrawingTool.entries.any { it.group == group },
            )
        }
        assertTrue(AnnotationEngine.DEFAULT_PRESETS.isNotEmpty())
    }

    @Test
    fun redmiNote9ProSpecDefaultsToBalanced1080p30() {
        val preset = DevicePerformanceOptimizer.computePreset(
            isLowRamFlag = false,
            totalRamMb = 5800L,
            freeStorageMb = 18_000L,
            max1080Fps = 60,
        )
        assertEquals("Balanced Studio Mode", preset.tierName)
        assertEquals(1080, preset.height)
        assertEquals(30, preset.fps)
        assertEquals(8, preset.bitrateMbps)
    }
}
