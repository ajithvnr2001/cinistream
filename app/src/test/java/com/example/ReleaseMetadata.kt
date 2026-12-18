package com.example

import org.junit.Assert.assertEquals

/** Single expected release for the existing feature suites. */
internal fun assertReleaseMetadata() {
    assertEquals(56, BuildConfig.VERSION_CODE)
    assertEquals("1.56", BuildConfig.VERSION_NAME)
    assertEquals("com.aistudio.cinestream.vqxkpm", BuildConfig.APPLICATION_ID)
}
