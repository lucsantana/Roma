// SPDX-License-Identifier: GPL-3.0-or-later
package android.util

/** Desktop stand-in for android.util.Log: writes to stderr so upstream log calls stay unchanged. */
object Log {
    const val VERBOSE = 2
    const val DEBUG = 3
    const val INFO = 4
    const val WARN = 5
    const val ERROR = 6

    @Volatile var minimumLevel: Int = INFO

    private fun write(level: Int, letter: Char, tag: String?, msg: String?, tr: Throwable? = null): Int {
        if (level < minimumLevel) return 0
        System.err.println("$letter/$tag: $msg")
        tr?.printStackTrace()
        return 0
    }

    @JvmStatic @JvmOverloads fun v(tag: String?, msg: String, tr: Throwable? = null) = write(VERBOSE, 'V', tag, msg, tr)
    @JvmStatic @JvmOverloads fun d(tag: String?, msg: String, tr: Throwable? = null) = write(DEBUG, 'D', tag, msg, tr)
    @JvmStatic @JvmOverloads fun i(tag: String?, msg: String, tr: Throwable? = null) = write(INFO, 'I', tag, msg, tr)
    @JvmStatic @JvmOverloads fun w(tag: String?, msg: String, tr: Throwable? = null) = write(WARN, 'W', tag, msg, tr)
    @JvmStatic fun w(tag: String?, tr: Throwable?) = write(WARN, 'W', tag, tr?.toString(), tr)
    @JvmStatic @JvmOverloads fun e(tag: String?, msg: String, tr: Throwable? = null) = write(ERROR, 'E', tag, msg, tr)
}
