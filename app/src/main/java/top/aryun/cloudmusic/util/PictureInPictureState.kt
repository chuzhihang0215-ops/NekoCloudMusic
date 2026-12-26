package top.aryun.cloudmusic.util

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 给 Compose 用的画中画状态。Activity 的 isInPictureInPictureMode 不是 Compose
 * 可观察状态，只读它的话进入/退出画中画时不一定能及时重组；MainActivity 在
 * onPictureInPictureModeChanged 里更新这个对象。
 */
object PictureInPictureState {
    var isInPip by mutableStateOf(false)
}
