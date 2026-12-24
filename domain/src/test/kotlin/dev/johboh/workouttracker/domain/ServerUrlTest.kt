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
        assertEquals(Valid("https://192.168.1.10:8000"), ServerUrl.parse("HTTPS://192.168.1.10:8000"))
        assertEquals(Valid("https://host.example"), ServerUrl.parse("https://HOST.example"))
    }

    @Test fun `plain http is refused, except to the device itself`() {
        assertEquals(Invalid("The address must start with https://"), ServerUrl.parse("http://192.168.1.10:8000"))
        assertEquals(Invalid("The address must start with https://"), ServerUrl.parse("http://workouts.example"))
        assertEquals(Valid("http://127.0.0.1:8000"), ServerUrl.parse("http://127.0.0.1:8000"))
    }

    @Test fun `rejects what is not an address`() {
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
