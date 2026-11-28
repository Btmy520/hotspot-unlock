package com.btmy.wifi7hotspot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import com.btmy.wifi7hotspot.compat.Jdk25SyntaxContract;
import org.junit.Test;

/**
 * Verifies JDK 25 language features (records, sealed pattern matching, unnamed variables, and
 * JEP 513 flexible constructor bodies) compile cleanly and remain compatible with minSdk 33.
 *
 * <p>中文：验证 JDK 25 语言特性在当前 Gradle/AGP 工具链下编译运行正常并保持 minSdk 33 向下兼容。
 */
public class Jdk25CompatibilityTest {

    @Test
    public void flexibleConstructorBodyValidatesBeforeSuper() {
        var label = new Jdk25SyntaxContract.SafeBandLabel("  6g-320MHz  ");
        assertEquals("6g-320MHz", label.normalizedLabel());
        assertThrows(
                IllegalArgumentException.class,
                () -> new Jdk25SyntaxContract.SafeBandLabel("   "));
    }

    @Test
    public void sealedRecordPatternMatchingAndUnnamedVariablesWork() {
        var legacy = new Jdk25SyntaxContract.LegacyBand(40);
        var sixGhz = new Jdk25SyntaxContract.HighSpeedBand("6g", 320, true);
        assertEquals("2.4g/40MHz", Jdk25SyntaxContract.describe(legacy));
        assertEquals("6g/320MHz", Jdk25SyntaxContract.describe(sixGhz));
    }
}
