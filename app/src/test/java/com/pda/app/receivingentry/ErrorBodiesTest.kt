package com.pda.app.receivingentry

import com.pda.app.data.ErrorBodies
import com.pda.app.data.errorResultFrom
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import retrofit2.Response

class ErrorBodiesTest {

    @Test
    fun `json string body is unwrapped`() {
        assertEquals("SN A1 已在本包裹录入,请去编辑该单元。", ErrorBodies.parse("\"SN A1 已在本包裹录入,请去编辑该单元。\""))
    }

    @Test
    fun `error object body is unwrapped`() {
        assertEquals("bad url", ErrorBodies.parse("""{"error":"bad url"}"""))
    }

    @Test
    fun `plain text body is returned as is`() {
        assertEquals("Expected multipart/form-data.", ErrorBodies.parse("Expected multipart/form-data."))
    }

    @Test
    fun `blank html and non string json give null`() {
        assertNull(ErrorBodies.parse(""))
        assertNull(ErrorBodies.parse("   "))
        assertNull(ErrorBodies.parse("<html>502</html>"))
        assertNull(ErrorBodies.parse("""{"title":"x"}"""))
        assertNull(ErrorBodies.parse("123"))
    }

    @Test
    fun `errorResultFrom keeps server text and code`() {
        val resp = Response.error<Unit>(409, "\"This receiving item has been voided; units cannot be added.\"".toResponseBody("application/json".toMediaType()))
        val err = errorResultFrom(resp, "Save failed")
        assertEquals("This receiving item has been voided; units cannot be added.", err.message)
        assertEquals(409, err.code)
    }

    @Test
    fun `errorResultFrom falls back by status`() {
        fun empty(code: Int) = Response.error<Unit>(code, "".toResponseBody("application/json".toMediaType()))
        assertEquals("Session expired, please sign in again", errorResultFrom(empty(401), "x").message)
        assertEquals("No permission, contact your administrator", errorResultFrom(empty(403), "x").message)
        assertEquals("Save failed (500)", errorResultFrom(empty(500), "Save failed").message)
    }
}
