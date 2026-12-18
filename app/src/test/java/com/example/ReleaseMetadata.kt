package com.example

import org.junit.Assert.assertEquals

/** Single expected release for the existing feature suites. */
internal fun assertReleaseMetadata() {
    assertEquals(57, BuildConfig.VERSION_CODE)
    assertEquals("1.57", BuildConfig.VERSION_NAME)
    assertEquals("com.aistudio.cinestream.vqxkpm", BuildConfig.APPLICATION_ID)
}
