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
 * 听筒 / 蓝牙耳机 / 有线耳机。拨出后对方振铃期间也该息屏 —— 手机贴到耳边时
 * 屏幕还亮着，容易误触。只有免提不启用（那时用户要盯着屏幕点界面）。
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
        // 听筒、蓝牙耳机、有线耳机都该息屏；免提不启用
        val shouldScreenOff = when (state.audioRoute) {
            CallAudioState.ROUTE_EARPIECE,
            CallAudioState.ROUTE_BLUETOOTH,
            CallAudioState.ROUTE_WIRED_HEADSET,
            CallAudioState.ROUTE_WIRED_OR_EARPIECE,
            -> true
            else -> false
        }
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
