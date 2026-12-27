package top.aryun.cloudmusic.player

import androidx.annotation.StringRes
import top.aryun.cloudmusic.R

/** 均衡器预设：5 个频段（低音 / 中低音 / 中音 / 中高音 / 高音）的 dB 增益。 */
data class EqPreset(
    val id: String,
    @StringRes val label: Int,
    val bands: List<Float>,
)

/** 移植自 md3Music 的均衡器预设表，频段按设备实际中心频率映射。 */
val EQ_PRESETS = listOf(
    EqPreset("normal", R.string.eq_preset_normal, listOf(0f, 0f, 0f, 0f, 0f)),
    EqPreset("pop", R.string.eq_preset_pop, listOf(-1f, 2f, 4f, 2f, -1f)),
    EqPreset("rock", R.string.eq_preset_rock, listOf(4f, -1f, 0f, 3f, 4f)),
    EqPreset("jazz", R.string.eq_preset_jazz, listOf(3f, 2f, -1f, 1f, 3f)),
    EqPreset("classical", R.string.eq_preset_classical, listOf(4f, 0f, -1f, 2f, 4f)),
    EqPreset("bass", R.string.eq_preset_bass, listOf(6f, 0f, 0f, 0f, 0f)),
    EqPreset("treble", R.string.eq_preset_treble, listOf(0f, 0f, 0f, 4f, 6f)),
    EqPreset("vocal", R.string.eq_preset_vocal, listOf(-2f, 2f, 4f, 3f, -1f)),
    EqPreset("electronic", R.string.eq_preset_electronic, listOf(4f, -2f, 0f, 3f, 5f)),
)

fun eqPresetById(id: String): EqPreset = EQ_PRESETS.firstOrNull { it.id == id } ?: EQ_PRESETS.first()
