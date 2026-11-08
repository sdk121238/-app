/** 将标准贴片物理边界透视映射回原图，旋转贴片时也能排除白色参考块。 */
package com.example.vitiligo.algorithms

import com.example.vitiligo.domain.model.ImagePoint
import com.example.vitiligo.camera.setPerspectiveTransform
import org.opencv.core.Mat
import org.opencv.core.Point
import kotlin.math.abs

/** 根据标记四角推算整张贴片的原图边界，供病灶分割排除参考色块。 */
internal fun stickerExclusion(corners: List<ImagePoint>): List<ImagePoint> {
    if (corners.size != 4) return emptyList()
    val h = Mat()
    try {
        setPerspectiveTransform(listOf(Point(0.0,0.0),Point(20.0,0.0),Point(20.0,20.0),Point(0.0,20.0)), corners.map { Point(it.x.toDouble(),it.y.toDouble()) }, h)
        val v=DoubleArray(9);h.get(0,0,v)
        return listOf(Point(-2.0,-4.0),Point(52.0,-4.0),Point(52.0,24.0),Point(-2.0,24.0)).map { p ->
            val d=v[6]*p.x+v[7]*p.y+v[8]
            require(abs(d)>1e-8)
            ImagePoint(((v[0]*p.x+v[1]*p.y+v[2])/d).toFloat(),((v[3]*p.x+v[4]*p.y+v[5])/d).toFloat())
        }
    } finally { h.release() }
}
