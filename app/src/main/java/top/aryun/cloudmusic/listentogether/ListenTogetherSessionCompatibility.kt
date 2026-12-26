package top.aryun.cloudmusic.listentogether

import top.aryun.cloudmusic.listentogether.protocol.ListenTogetherRoomState
import top.aryun.cloudmusic.listentogether.session.resolveListenTogetherJoinAutoPauseCause as resolveSessionJoinAutoPauseCause

internal fun resolveListenTogetherJoinAutoPauseCause(
    autoPauseOnJoin: Boolean,
    role: String?,
    state: ListenTogetherRoomState
): String? {
    return resolveSessionJoinAutoPauseCause(
        autoPauseOnJoin = autoPauseOnJoin,
        role = role,
        state = state
    )
}
