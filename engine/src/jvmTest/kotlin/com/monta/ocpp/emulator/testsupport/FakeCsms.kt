package com.monta.ocpp.emulator.testsupport

import com.monta.library.ocpp.common.serialization.Message
import com.monta.library.ocpp.common.serialization.ParsingResult
import com.monta.library.ocpp.v16.client.OcppClientV16
import com.monta.ocpp.emulator.interceptor.service.MessageInterceptor
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import tools.jackson.databind.JsonNode
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class FakeCsms(
    private val identity: String,
) {

    companion object {
        private const val CALL_TIMEOUT_MILLIS = 5_000L
        private const val CALL_POLL_MILLIS = 10L
    }

    data class Sent(
        val uniqueId: String,
        val action: String,
        val payload: JsonNode,
    )

    private val serializer = MessageInterceptor.serializer
    private val overrides = ConcurrentHashMap<String, String>()
    private val nextTransactionId = AtomicInteger(1000)

    val sent = CopyOnWriteArrayList<Sent>()

    private val responses = ConcurrentHashMap<String, JsonNode>()
    private val errors = ConcurrentHashMap<String, String>()

    lateinit var client: OcppClientV16

    fun respondTo(
        action: String,
        payloadJson: String,
    ) {
        overrides[action] = payloadJson
    }

    suspend fun onFrame(
        rawMessage: String,
    ) {
        val parsed = serializer.parse(rawMessage)
        if (parsed !is ParsingResult.Success) {
            return
        }
        when (val message = parsed.value) {
            is Message.Request -> {
                sent.add(Sent(uniqueId = message.uniqueId, action = message.action, payload = message.payload))

                val responsePayload = overrides[message.action] ?: defaultConfirmation(message.action)
                client.receiveMessage(identity, """[3,"${message.uniqueId}",$responsePayload]""")
            }

            is Message.Response -> {
                responses[message.uniqueId] = message.payload
            }

            is Message.Error -> {
                errors[message.uniqueId] = "${message.errorCode}: ${message.errorDescription}"
            }
        }
    }

    suspend fun send(
        action: String,
        payloadJson: String = "{}",
        uniqueId: String = UUID.randomUUID().toString(),
    ) {
        client.receiveMessage(identity, """[2,"$uniqueId","$action",$payloadJson]""")
    }

    suspend fun call(
        action: String,
        payloadJson: String = "{}",
    ): JsonNode {
        val uniqueId = UUID.randomUUID().toString()
        send(action = action, payloadJson = payloadJson, uniqueId = uniqueId)
        val answered = withTimeoutOrNull(CALL_TIMEOUT_MILLIS) {
            while (!responses.containsKey(uniqueId) && !errors.containsKey(uniqueId)) {
                delay(CALL_POLL_MILLIS)
            }
            true
        }
        checkNotNull(answered) {
            "the charge point sent no response to $action"
        }
        val error = errors[uniqueId]
        check(error == null) {
            "the charge point answered $action with an error: $error"
        }
        return checkNotNull(responses[uniqueId]) {
            "the charge point sent no response to $action"
        }
    }

    fun actions(): List<String> {
        return sent.map { frame -> frame.action }
    }

    fun countOf(
        action: String,
    ): Int {
        return sent.count { frame -> frame.action == action }
    }

    fun lastOf(
        action: String,
    ): Sent? {
        return sent.lastOrNull { frame -> frame.action == action }
    }

    fun allOf(
        action: String,
    ): List<Sent> {
        return sent.filter { frame -> frame.action == action }
    }

    fun clear() {
        sent.clear()
    }

    private fun defaultConfirmation(
        action: String,
    ): String {
        val now = DateTimeFormatter.ISO_INSTANT.format(ZonedDateTime.now(ZoneOffset.UTC))
        return when (action) {
            "BootNotification" -> """{"status":"Accepted","currentTime":"$now","interval":300}"""
            "Heartbeat" -> """{"currentTime":"$now"}"""
            "Authorize" -> """{"idTagInfo":{"status":"Accepted"}}"""
            "StartTransaction" -> {
                """{"transactionId":${nextTransactionId.getAndIncrement()},"idTagInfo":{"status":"Accepted"}}"""
            }

            "StopTransaction" -> """{"idTagInfo":{"status":"Accepted"}}"""
            "DataTransfer" -> """{"status":"Accepted"}"""
            else -> "{}"
        }
    }
}
