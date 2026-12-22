package com.knj.keyweave.runtime

import com.knj.keyweave.protocol.Q36VendorInputCodec

internal class Q36L3Input {
    var pressed = false
        private set

    fun sample(frame: ByteArray): Boolean? {
        val keys = Q36VendorInputCodec.decodeKeys(frame) ?: return null
        val down = 0x96 in keys
        if (down == pressed) return null
        pressed = down
        return down
    }
}
