package com.colheitagps.app

import org.junit.Assert.*
import org.junit.Test

class DrawingHistoryTest {
    @Test fun undoRedoAndNewBranchesPreserveTheRightGeometryOrder() {
        val h=DrawingHistory<String>({it.length})
        h.record("empty");h.record("first")
        assertEquals("first",h.undo("second"));assertEquals("empty",h.undo("first"))
        assertEquals("first",h.redo("empty"));assertEquals("second",h.redo("first"))
        assertEquals("first",h.undo("second"));h.record("first")
        assertNull(h.redo("another paint"))
    }
    @Test fun historyNeverRetainsUnlimitedOldPaintings() {
        val h=DrawingHistory<String>({it.length},limit=3,maxWeight=9)
        for(i in 1..10) h.record("$i".padStart(3,'0'))
        var count=0;while(h.undo("now")!=null) count++
        assertTrue(count<=3)
    }
}
