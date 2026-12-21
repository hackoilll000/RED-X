package com.example

import com.example.core.annotation.AnnotationElement
import com.example.core.annotation.AnnotationEngine
import com.example.core.annotation.BrushStyle
import com.example.core.annotation.DrawingTool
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
        assertFalse(engine.canUndo)
        assertFalse(engine.canRedo)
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
}
