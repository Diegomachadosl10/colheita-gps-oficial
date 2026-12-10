package com.colheitagps.app

import android.graphics.PointF
import kotlin.math.abs

internal object PaintGeometry {
    fun valid(points:List<PointF>):Boolean {
        if(points.size !in 3..500||points.any {!it.x.isFinite()||!it.y.isFinite()}) return false
        if(points.map {it.x to it.y}.distinct().size!=points.size) return false
        var area=0.0
        for(i in points.indices) {val a=points[i];val b=points[(i+1)%points.size];area+=a.x.toDouble()*b.y-b.x.toDouble()*a.y}
        if(abs(area)<1.0) return false
        fun cross(a:PointF,b:PointF,c:PointF)=(b.x-a.x).toDouble()*(c.y-a.y)-(b.y-a.y).toDouble()*(c.x-a.x)
        fun on(a:PointF,b:PointF,p:PointF)=p.x in minOf(a.x,b.x)..maxOf(a.x,b.x)&&p.y in minOf(a.y,b.y)..maxOf(a.y,b.y)
        fun intersects(a:PointF,b:PointF,c:PointF,d:PointF):Boolean {
            val x=cross(a,b,c);val y=cross(a,b,d);val u=cross(c,d,a);val v=cross(c,d,b)
            return (x*y<0&&u*v<0)||(abs(x)<1e-6&&on(a,b,c))||(abs(y)<1e-6&&on(a,b,d))||
                (abs(u)<1e-6&&on(c,d,a))||(abs(v)<1e-6&&on(c,d,b))
        }
        for(i in points.indices) for(j in i+1 until points.size) {
            if(j==i+1||(i==0&&j==points.lastIndex)) continue
            if(intersects(points[i],points[(i+1)%points.size],points[j],points[(j+1)%points.size])) return false
        }
        return true
    }
}
