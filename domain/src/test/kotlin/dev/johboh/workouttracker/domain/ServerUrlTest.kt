package dev.johboh.workouttracker.domain

import dev.johboh.workouttracker.domain.ServerUrl.Result.Invalid
import dev.johboh.workouttracker.domain.ServerUrl.Result.Valid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerUrlTest {
    @Test fun `trims blanks and trailing slashes`() {
        assertEquals(Valid("https://workouts.example"), ServerUrl.parse("  https://workouts.example/ "))
        assertEquals(Valid("https://example.org/api"), ServerUrl.parse("https://example.org/api//"))
    }

    @Test fun `lower-cases scheme and host and keeps port`() {
        assertEquals(Valid("http://192.168.1.10:8000"), ServerUrl.parse("HTTP://192.168.1.10:8000"))
        assertEquals(Valid("https://host.example"), ServerUrl.parse("https://HOST.example"))
    }

    @Test fun `rejects what is not an http address`() {
        listOf(
            "",
            "   ",
            "workouts.example",
            "ftp://host",
            "https://",
            "https://host/?x=1",
            "https://host/#top",
            "https://user:pw@host",
            "https://ho st",
        ).forEach { assertTrue("'$it' should be invalid", ServerUrl.parse(it) is Invalid) }
    }
}
