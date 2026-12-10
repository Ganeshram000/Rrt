package com.sheru.ai.nativeengine

object SheruWakeWordNative {
    init {
        System.loadLibrary("sheru_wakeword")
    }

    external fun resetState()

    external fun processAudioFrame(pcmFrame: ShortArray, length: Int, sensitivity: Float): Int
}
