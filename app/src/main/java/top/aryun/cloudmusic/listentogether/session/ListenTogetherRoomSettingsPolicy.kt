package top.aryun.cloudmusic.listentogether.session

import top.aryun.cloudmusic.listentogether.protocol.ListenTogetherRoomSettings

internal fun ListenTogetherRoomSettings?.normalized(): ListenTogetherRoomSettings {
    return this ?: ListenTogetherRoomSettings()
}
