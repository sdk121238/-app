/** 纯几何检查：拒绝退化、自交和非有限轮廓，避免错误点序产生看似有效的面积。 */
package com.example.vitiligo.algorithms

import com.example.vitiligo.domain.model.ImagePoint
import kotlin.math.abs

object ContourGeometry {
    /** 检查轮廓是否具有有效面积且无重复点、自交或非法坐标。 */
    fun isValid(points: List<ImagePoint>): Boolean {
        if (points.size < 3 || points.any { !it.x.isFinite() || !it.y.isFinite() } || points.distinct().size != points.size) return false
        /** 计算三点叉积，判断非相邻边是否相交。 */
        fun cross(a: ImagePoint,b: ImagePoint,c: ImagePoint) = (b.x-a.x).toDouble()*(c.y-a.y)-(b.y-a.y).toDouble()*(c.x-a.x)
        val sum = points.indices.sumOf { i -> val a=points[i];val b=points[(i+1)%points.size];a.x.toDouble()*b.y-b.x.toDouble()*a.y }
        if (abs(sum) < 2.0) return false
        for (i in points.indices) for (j in i+1 until points.size) {
            if (j == i+1 || (i==0 && j==points.lastIndex)) continue
            val a=points[i];val b=points[(i+1)%points.size];val c=points[j];val d=points[(j+1)%points.size]
            if (cross(a,b,c)*cross(a,b,d) <= 0 && cross(c,d,a)*cross(c,d,b) <= 0 &&
                maxOf(minOf(a.x,b.x),minOf(c.x,d.x)) <= minOf(maxOf(a.x,b.x),maxOf(c.x,d.x)) &&
                maxOf(minOf(a.y,b.y),minOf(c.y,d.y)) <= minOf(maxOf(a.y,b.y),maxOf(c.y,d.y))) return false
        }
        return true
    }
}
