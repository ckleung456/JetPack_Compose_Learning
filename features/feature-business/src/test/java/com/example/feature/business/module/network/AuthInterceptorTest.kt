package com.example.feature.business.module.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AuthInterceptorTest {

    @Test
    fun `the server's key wins over the build's`() {
        assertEquals("server-key", AuthInterceptor.yelpKey("server-key", "build-key"))
    }

    @Test
    fun `without a server key the build's key is used`() {
        assertEquals("build-key", AuthInterceptor.yelpKey(null, "build-key"))
        assertEquals("build-key", AuthInterceptor.yelpKey(" ", "build-key"))
    }

    @Test
    fun `with neither, the request is not signed`() {
        // A release build: no key of its own.
        assertNull(AuthInterceptor.yelpKey(null, ""))
        assertNull(AuthInterceptor.yelpKey("", " "))
    }
}
