/** 合成像素回归：验证区域连通、种子选择、背景拒绝和贴片排除，不代表真实病例准确率。 */
package com.example.vitiligo.domain

import com.example.vitiligo.algorithms.RegionMask
import org.junit.Assert.*
import org.junit.Test

class RegionMaskTest {
    private fun image() = IntArray(10000) { 0xff886655.toInt() }.also { p -> for (y in 30..60) for (x in 30..60) p[y*100+x] = 0xffdddddd.toInt() }
    @Test fun proposesEnclosedBrightRegion() { assertEquals(31*31, RegionMask.select(image(),100,100,null,26)!!.count { it }) }
    @Test fun uniformImageIsRejected() { assertNull(RegionMask.select(IntArray(10000) { 0xffeeeeee.toInt() },100,100,null,26)) }
    @Test fun seedDoesNotGrowIntoOtherColors() { assertEquals(31*31,RegionMask.select(image(),100,100,40*100+40,26)!!.count { it }) }
    @Test fun excludedSeedIsRejected() { val blocked=BooleanArray(10000);blocked[4040]=true;assertNull(RegionMask.select(image(),100,100,4040,26,blocked)) }
    @Test fun edgeConnectedBackgroundIsRejected() { assertNull(RegionMask.select(image(),100,100,0,26)) }
}
