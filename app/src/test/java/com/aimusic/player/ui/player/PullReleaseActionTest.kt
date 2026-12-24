package com.aimusic.player.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 下拉关闭「事件终止 → 结算」接线的回归用例。
 *
 * 生产代码的写法是
 * `settlePull(pullGestureEndAction(end, pullY, closeThreshold, closing))`，
 * 也就是把真实的手势终止原因原样交给这个纯函数；这里用同样的参数形状断言，
 * 保证被测路径就是线上跑的那条。
 *
 * 历史问题（两次打回）：
 * 1) 先 `settleJob?.cancel()` 再判 closing，导致第二次下拉取消掉正在跑的离场协程
 *    （onBack 在里面），页面停在偏移位置；
 * 2) 指针缺失 / 位移被消费 / 正常松手共用同一段收尾，于是「手势被歌词滚屏打断」
 *    这种取消路径在过阈值时也会 pop。
 */
class PullReleaseActionTest {

    private val threshold = 132f

    /** 离场动画进行中：无论终止原因与位移如何，都不许再结算一次。 */
    @Test
    fun `离场动画进行中永远不会再次结算`() {
        PullGestureEnd.entries.forEach { end ->
            listOf(0f, threshold * 0.5f, threshold, threshold * 3f).forEach { pullY ->
                assertEquals(
                    "$end / pullY=$pullY：离场中必须 IGNORE",
                    PullReleaseAction.IGNORE,
                    pullGestureEndAction(end, pullY, threshold, closing = true),
                )
            }
        }
    }

    /** 只有「有效且未被消费的松手」才可能关闭。 */
    @Test
    fun `只有正常松手才可能关闭`() {
        assertEquals(
            PullReleaseAction.CLOSE,
            pullGestureEndAction(PullGestureEnd.RELEASED, threshold, threshold, closing = false),
        )
        assertEquals(
            PullReleaseAction.CLOSE,
            pullGestureEndAction(PullGestureEnd.RELEASED, threshold * 3f, threshold, closing = false),
        )
    }

    /** 消费路径（歌词滚屏、横向翻页）：即使拖得很深也只回弹。 */
    @Test
    fun `被消费的手势过阈值也只回弹`() {
        assertEquals(
            PullReleaseAction.SPRING_BACK,
            pullGestureEndAction(PullGestureEnd.CONSUMED, threshold * 2.5f, threshold, closing = false),
        )
    }

    /** 异常终止（指针消失 / 事件流中断）：即使拖得很深也只回弹。 */
    @Test
    fun `指针丢失过阈值也只回弹`() {
        assertEquals(
            PullReleaseAction.SPRING_BACK,
            pullGestureEndAction(PullGestureEnd.POINTER_LOST, threshold * 2.5f, threshold, closing = false),
        )
        assertEquals(
            PullReleaseAction.SPRING_BACK,
            pullGestureEndAction(PullGestureEnd.POINTER_LOST, 0f, threshold, closing = false),
        )
    }

    /** 正常松手但没过阈值：回弹。 */
    @Test
    fun `没过阈值一律回弹`() {
        assertEquals(
            PullReleaseAction.SPRING_BACK,
            pullGestureEndAction(PullGestureEnd.RELEASED, threshold - 1f, threshold, closing = false),
        )
        assertEquals(
            PullReleaseAction.SPRING_BACK,
            pullGestureEndAction(PullGestureEnd.RELEASED, 0f, threshold, closing = false),
        )
    }
}
