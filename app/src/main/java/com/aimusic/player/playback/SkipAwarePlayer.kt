package com.aimusic.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * 车机 / 语音助手走 [seekToPrevious] / [seekToNext]，
 * Media3 默认上一首会先回到当前曲开头，下一首在部分车机上也不切歌。
 * 应用内按钮直接调 seekToPreviousMediaItem，所以看起来“软件里正常、车机不正常”。
 */
@OptIn(UnstableApi::class)
class SkipAwarePlayer(player: Player) : ForwardingPlayer(player) {

    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands()
            .buildUpon()
            .add(Player.COMMAND_SEEK_TO_NEXT)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS)
            .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .build()

    override fun seekToPrevious() {
        if (hasPreviousMediaItem()) {
            seekToPreviousMediaItem()
        } else {
            seekTo(0)
        }
    }

    override fun seekToNext() {
        if (hasNextMediaItem()) {
            seekToNextMediaItem()
        }
    }

    /** 与 [getAvailableCommands] 的声明保持一致，避免 controller 侧按钮状态矛盾 */
    override fun isCommandAvailable(command: Int): Boolean {
        if (command == Player.COMMAND_SEEK_TO_NEXT ||
            command == Player.COMMAND_SEEK_TO_PREVIOUS ||
            command == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM ||
            command == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
        ) {
            return true
        }
        return super.isCommandAvailable(command)
    }
}
