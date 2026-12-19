package com.juggernaut.iptv.data

import java.io.Reader

class SanitizingReader(private val inner: Reader) : Reader() {
    private val innerBuf = CharArray(8192)
    private var innerPos = 0
    private var innerLen = 0
    private val pending = ArrayDeque<Char>()
    private val entityPattern = Regex("^&(amp|lt|gt|quot|apos|#\\d{1,7}|#x[0-9a-fA-F]{1,6});")

    private fun refill(): Boolean {
        if (innerPos < innerLen) return true
        innerLen = inner.read(innerBuf, 0, innerBuf.size)
        innerPos = 0
        return innerLen > 0
    }

    private fun ensureAvailable(n: Int) {
        while (innerLen - innerPos < n) {
            if (innerPos > 0) {
                val rem = innerLen - innerPos
                System.arraycopy(innerBuf, innerPos, innerBuf, 0, rem)
                innerPos = 0
                innerLen = rem
            }
            if (innerLen >= innerBuf.size) break
            val read = inner.read(innerBuf, innerLen, innerBuf.size - innerLen)
            if (read <= 0) break
            innerLen += read
        }
    }

    private fun fillPending(): Boolean {
        while (pending.isEmpty()) {
            if (!refill()) return false
            val c = innerBuf[innerPos]
            if (c != '&') {
                pending.addLast(c)
                innerPos++
            } else {
                ensureAvailable(12)
                val avail = innerLen - innerPos
                val take = minOf(avail, 12)
                val sb = StringBuilder(take)
                for (i in 0 until take) sb.append(innerBuf[innerPos + i])
                val m = entityPattern.find(sb.toString())
                if (m != null) {
                    for (ch in m.value) pending.addLast(ch)
                    innerPos += m.value.length
                } else {
                    for (ch in "&amp;") pending.addLast(ch)
                    innerPos++
                }
            }
        }
        return true
    }

    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!fillPending()) return -1
        var count = 0
        while (count < len && pending.isNotEmpty()) {
            cbuf[off + count] = pending.removeFirst()
            count++
        }
        return count
    }

    override fun close() {
        inner.close()
    }
}
