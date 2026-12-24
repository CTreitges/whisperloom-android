package com.chris.whisperloom

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

/** Audit B11: Der Wrapper prueft das geladene Gradle gegen eine feste Pruefsumme — nach jedem Versionswechsel neu eintragen. */
class GradleWrapperTest {

    @Test fun dasGradlePaketHatEineFestePruefsumme() {
        val file = listOf("gradle/wrapper/gradle-wrapper.properties", "../gradle/wrapper/gradle-wrapper.properties").map(::File).first { it.exists() }
        val wrapper = Properties().apply { file.reader().use(::load) }
        val sum = wrapper.getProperty("distributionSha256Sum").orEmpty()
        assertTrue("distributionSha256Sum fehlt oder ist kein SHA-256: '$sum'", Regex("[0-9a-f]{64}").matches(sum))
    }
}
