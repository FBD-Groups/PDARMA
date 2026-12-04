package com.pda.app.receivingentry

import com.pda.app.data.NetworkResult
import com.pda.app.data.awaitResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class AwaitResultTest {
    @Test
    fun `skips Loading and returns the terminal result`() = runTest {
        assertEquals(NetworkResult.Success(3), result(NetworkResult.Success(3)).awaitResult())
        assertEquals(NetworkResult.Error("x", 409), result<Int>(NetworkResult.Error("x", 409)).awaitResult())
    }
}
