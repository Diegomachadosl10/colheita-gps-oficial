package com.colheitagps.app

/** Bounded in-memory undo; immutable snapshots supplied by the map keep old geometry intact. */
internal class DrawingHistory<T>(private val weight:(T)->Int,private val limit:Int=20,private val maxWeight:Int=100_000) {
    private val previous=mutableListOf<T>()
    private val next=mutableListOf<T>()
    fun clear() {previous.clear();next.clear()}
    fun record(value:T) {if(previous.lastOrNull()!=value) previous.add(value);next.clear();trim()}
    fun undo(current:T):T? {
        if(previous.isEmpty()) return null
        val value=previous.removeAt(previous.lastIndex);next.add(current);trim();return value
    }
    fun redo(current:T):T? {
        if(next.isEmpty()) return null
        val value=next.removeAt(next.lastIndex);previous.add(current);trim();return value
    }
    private fun trim() {
        while(previous.size+next.size>limit||previous.sumOf(weight)+next.sumOf(weight)>maxWeight) {
            if(previous.isNotEmpty()) previous.removeAt(0) else if(next.isNotEmpty()) next.removeAt(0) else break
        }
    }
}
