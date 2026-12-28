package com.wangj.xperiadialer.call

import android.content.Context
import android.os.PowerManager
import android.telecom.CallAudioState
import android.util.Log

/**
 * 通话时贴近耳朵自动息屏。
 *
 * 第三方 InCallService 不会自动获得这个能力（那是系统拨号器才有的待遇），
 * 必须自己持有 PROXIMITY_SCREEN_OFF_WAKE_LOCK。系统会接管距离传感器：
 * 物体靠近 → 关屏，离开 → 亮屏。
 *
 * 触发条件：**通话中（ACTIVE）或拨出尚未接通（DIALING）**，且音频路由是
 * 听筒或蓝牙耳机。拨出后对方振铃期间也该息屏 —— 手机贴到耳边时屏幕还亮着，
 * 容易误触。
 *
 * 蓝牙耳机也启用：耳机通常是入耳的，用户不会盯着手机屏幕；手机还在手里或
 * 口袋里贴着身体时亮着屏既费电又容易误触。免提 / 有线耳机仍不启用 ——
 * 这两者用户通常要看屏幕（免提要点界面、有线耳机可能举着手机看画面）。
 */
object ProximityScreenOff {

    private const val TAG = "ProximityScreenOff"

    private var wakeLock: PowerManager.WakeLock? = null

    /** 根据当前通话状态决定是否持有 proximity 锁 */
    fun update(context: Context, state: CallUiState) {
        /*
         * DIALING 也要算进来：它覆盖「刚拨出 / 对方振铃 / 接通前」整段。
         * 原来只认 ACTIVE，拨出到接通这段窗口里 proximity 锁是空的，
         * 用户贴耳朵时屏幕不会灭，这就是之前反馈的问题。
         */
        val hasLiveCall = state.calls.any {
            it.phase == CallPhase.ACTIVE || it.phase == CallPhase.DIALING
        }
        // 听筒和蓝牙耳机都该息屏（蓝牙耳机实际使用时手机会贴到耳边/口袋）
        val shouldScreenOff =
            state.audioRoute == CallAudioState.ROUTE_EARPIECE ||
                state.audioRoute == CallAudioState.ROUTE_BLUETOOTH
        setEnabled(context.applicationContext, hasLiveCall && shouldScreenOff)
    }

    fun release() {
        runCatching {
            wakeLock?.takeIf { it.isHeld }?.release()
        }.onFailure { Log.w(TAG, "release failed", it) }
        wakeLock = null
        Log.i(TAG, "released")
    }

    @Suppress("DEPRECATION")
    private fun setEnabled(context: Context, enabled: Boolean) {
        if (enabled) {
            val lock = wakeLock ?: run {
                val pm = context.getSystemService(PowerManager::class.java) ?: return
                pm.newWakeLock(
                    PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                    "XperiaDialer:proximity"
                ).apply {
                    setReferenceCounted(false)
                    wakeLock = this
                }
            }
            if (!lock.isHeld) {
                runCatching { lock.acquire() }
                    .onFailure { Log.w(TAG, "acquire failed", it) }
                Log.i(TAG, "acquired (screen off on proximity)")
            }
        } else {
            wakeLock?.let {
                if (it.isHeld) {
                    runCatching { it.release() }
                        .onFailure { e -> Log.w(TAG, "release failed", e) }
                    Log.i(TAG, "released (state changed)")
                }
            }
        }
    }
}
