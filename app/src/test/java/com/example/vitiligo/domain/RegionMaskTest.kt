/** 合成像素回归：验证区域连通、种子选择、背景拒绝和贴片排除，不代表真实病例准确率。 */
package com.example.vitiligo.domain

import com.example.vitiligo.algorithms.RegionMask
import org.junit.Assert.*
import org.junit.Test

class RegionMaskTest {
    /** 生成带封闭亮色方块的合成图，提供确定的区域面积。 */
    private fun image() = IntArray(10000) { 0xff886655.toInt() }.also { p -> for (y in 30..60) for (x in 30..60) p[y*100+x] = 0xffdddddd.toInt() }
    /** 验证自动选择得到封闭亮色区域的全部像素。 */
    @Test fun proposesEnclosedBrightRegion() { assertEquals(31*31, RegionMask.select(image(),100,100,null,26)!!.count { it }) }
    /** 验证均匀图像不会被误识别为病灶区域。 */
    @Test fun uniformImageIsRejected() { assertNull(RegionMask.select(IntArray(10000) { 0xffeeeeee.toInt() },100,100,null,26)) }
    /** 验证种子扩展受颜色差异限制，不进入周围背景。 */
    @Test fun seedDoesNotGrowIntoOtherColors() { assertEquals(31*31,RegionMask.select(image(),100,100,40*100+40,26)!!.count { it }) }
    /** 验证被排除的种子像素无法触发区域选择。 */
    @Test fun excludedSeedIsRejected() { val blocked=BooleanArray(10000);blocked[4040]=true;assertNull(RegionMask.select(image(),100,100,4040,26,blocked)) }
    /** 验证与图像边缘相连的背景区域被拒绝。 */
    @Test fun edgeConnectedBackgroundIsRejected() { assertNull(RegionMask.select(image(),100,100,0,26)) }
}
