package top.aryun.cloudmusic.listentogether.playback

import top.aryun.cloudmusic.core.model.Song
import top.aryun.cloudmusic.listentogether.mapping.toListenTogetherTrackOrNull

internal fun Song?.isShareableForListenTogether(): Boolean {
    return this?.toListenTogetherTrackOrNull() != null
}

internal fun List<Song>.hasShareableListenTogetherTrackAt(index: Int): Boolean {
    return getOrNull(index).isShareableForListenTogether()
}
