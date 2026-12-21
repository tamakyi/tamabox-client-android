package one.shiroko.tamabox.client.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 更新器 SHA-256 校验判定。
 *
 * 回归点：直连下载成功但校验文件拉取失败（expected=null）曾静默放行安装未校验 APK，
 * 这里锁定 UNAVAILABLE 结论必须出现，由调用方 fail-closed。
 */
class UpdateManagerChecksumTest {
    private val actual = "a".repeat(64)

    @Test
    fun verified_whenHashesMatchIgnoringCase() {
        assertEquals(ChecksumVerdict.OK, verifySha256(actual.uppercase(), actual))
        assertEquals(ChecksumVerdict.OK, verifySha256("  ${actual}  ", actual))
    }

    @Test
    fun mismatch_whenHashesDiffer() {
        val other = "b".repeat(64)
        assertEquals(ChecksumVerdict.MISMATCH, verifySha256(other, actual))
    }

    @Test
    fun unavailable_whenExpectedMissing_regressionFailOpen() {
        // 直连下载 + 校验文件拉取失败：必须是 UNAVAILABLE，绝不能当作 OK 放行。
        assertEquals(ChecksumVerdict.UNAVAILABLE, verifySha256(null, actual))
        assertEquals(ChecksumVerdict.UNAVAILABLE, verifySha256("", actual))
        assertEquals(ChecksumVerdict.UNAVAILABLE, verifySha256("   ", actual))
    }

    @Test
    fun unavailable_whenExpectedMalformed() {
        assertEquals(ChecksumVerdict.UNAVAILABLE, verifySha256("abc", actual))
        assertEquals(ChecksumVerdict.UNAVAILABLE, verifySha256("z".repeat(64), actual))
        assertEquals(ChecksumVerdict.UNAVAILABLE, verifySha256("a".repeat(65), actual))
        // 校验文件常见格式 "<hash>  filename"，fetchExpectedSha256 会先取首个 token；
        // 若整串直接传入，也应判为不可用而不是误判相等。
        assertEquals(ChecksumVerdict.UNAVAILABLE, verifySha256("$actual  app.apk", actual))
    }
}
