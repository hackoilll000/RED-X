package com.example.core.reliability

import android.content.Context
import com.example.core.model.RecordingState
import com.example.service.ScreenRecordService
import kotlinx.coroutines.flow.StateFlow

/**
 * Single authoritative command gateway for UI screens, FloatingControlService,
 * Notification actions, and Quick Settings tile.
 * All recording controls route through this controller so state can never diverge.
 */
object RecordingController {

    fun dispatchStop(context: Context): Boolean =
        ScreenRecordService.dispatchAction(context, ScreenRecordService.ACTION_STOP)

    fun dispatchPause(context: Context): Boolean =
        ScreenRecordService.dispatchAction(context, ScreenRecordService.ACTION_PAUSE)

    fun dispatchResume(context: Context): Boolean =
        ScreenRecordService.dispatchAction(context, ScreenRecordService.ACTION_RESUME)

    fun dispatchToggleMic(context: Context): Boolean =
        ScreenRecordService.dispatchAction(context, ScreenRecordService.ACTION_TOGGLE_MIC)

    fun dispatchScreenshot(context: Context): Boolean =
        ScreenRecordService.dispatchAction(context, ScreenRecordService.ACTION_SCREENSHOT)

    fun isServiceActive(): Boolean = ScreenRecordService.isServiceActive()

    fun isActiveState(state: RecordingState): Boolean =
        state == RecordingState.RECORDING ||
            state == RecordingState.PAUSED ||
            state == RecordingState.INITIALIZING
}
