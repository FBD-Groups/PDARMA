package com.pda.app.receivingentry

import com.pda.app.data.api.model.CreateItemRequest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Test

class CreateItemRequestSerializationTest {
    /** 跟 NetworkModule.provideJson() 一致：没有 encodeDefaults。 */
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    @Test
    fun `source AI is actually encoded`() {
        val body = json.encodeToString(CreateItemRequest(receivingBatchId = 1, source = "AI"))
        assertTrue(body, body.contains("\"source\":\"AI\""))
    }
}
