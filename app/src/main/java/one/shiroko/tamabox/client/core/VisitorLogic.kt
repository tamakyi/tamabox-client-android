package one.shiroko.tamabox.client.core

import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64

/**
 * 解本地算式验证码（服务端 captcha_type=math，题目如 "12 × 3 ="）。
 * 返回 null 表示题目形态不认识，调用方应提示刷新。
 */
internal fun solveMathQuestion(rawQuestion: String): Long? {
    val m = Regex("""(\d+)\s*([+\-×*x])\s*(\d+)""").find(rawQuestion) ?: return null
    val a = m.groupValues[1].toLongOrNull() ?: return null
    val b = m.groupValues[3].toLongOrNull() ?: return null
    return when (m.groupValues[2]) {
        "+" -> a + b
        "-" -> a - b
        "×", "*", "x" -> a * b
        else -> null
    }
}

/**
 * 解 ALTCHA 工作量证明并返回可提交的 base64 载荷。
 * 算法与 altcha-lib-go 的 VerifySolutionSafe 对齐：sha256(salt + number) == challenge。
 * 解题在调用方指定的后台线程执行；本函数自身不做线程调度。
 */
internal fun solveAltchaChallenge(ch: VisitorAltchaChallenge): String? {
    if (ch.algorithm != "SHA-256" || ch.challenge.isBlank() || ch.salt.isBlank() || ch.signature.isBlank()) return null
    if (ch.maxNumber < 0 || ch.maxNumber > 5_000_000) return null
    val digest = MessageDigest.getInstance("SHA-256")
    val wanted = ch.challenge.lowercase()
    for (n in 0L..ch.maxNumber) {
        digest.reset()
        val bytes = digest.digest((ch.salt + n.toString()).toByteArray(Charsets.UTF_8))
        if (hex(bytes) == wanted) {
            val payload = JSONObject()
                .put("algorithm", ch.algorithm)
                .put("challenge", ch.challenge)
                .put("number", n)
                .put("salt", ch.salt)
                .put("signature", ch.signature)
            return Base64.getEncoder().encodeToString(payload.toString().toByteArray(Charsets.UTF_8))
        }
    }
    return null
}

private fun hex(bytes: ByteArray): String {
    val out = CharArray(bytes.size * 2)
    val digits = "0123456789abcdef"
    for (i in bytes.indices) {
        val v = bytes[i].toInt() and 0xff
        out[i * 2] = digits[v ushr 4]
        out[i * 2 + 1] = digits[v and 0x0f]
    }
    return String(out)
}
