package top.aryun.cloudmusic.listentogether.session

import top.aryun.cloudmusic.listentogether.protocol.ListenTogetherRoomState

internal fun shouldApplyListenTogetherClosedRoomPause(
    state: ListenTogetherRoomState
): Boolean {
    return state.playback.state == "paused"
}
