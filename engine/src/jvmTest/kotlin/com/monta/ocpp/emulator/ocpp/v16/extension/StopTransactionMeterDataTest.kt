package com.monta.ocpp.emulator.ocpp.v16.extension

import com.monta.library.ocpp.v16.core.Reason
import com.monta.ocpp.emulator.chargepoint.core.model.MeterType
import com.monta.ocpp.emulator.chargepoint.transaction.entity.ChargePointTransactionDAO
import com.monta.ocpp.emulator.testsupport.EmulatorHarness
import com.monta.ocpp.emulator.testsupport.EmulatorSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.ranges.shouldBeIn
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldStartWith
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import tools.jackson.databind.JsonNode

class StopTransactionMeterDataTest : EmulatorSpec({

    val oneDecimal = Regex("""\d+\.\d""")

    suspend fun chargeAndStop(
        meterType: MeterType,
        startMeter: Double = 1000.0,
        endMeter: Double = 3500.0,
    ): EmulatorHarness {
        val emulator = EmulatorHarness.start(meterType = meterType)
        emulator.engine.authorize(emulator.connectorId, "ABCD1234")
        transaction {
            val stored = ChargePointTransactionDAO.all().single()
            stored.startMeter = startMeter
            stored.endMeter = endMeter
        }
        emulator.csms.clear()
        emulator.engine.stopTransaction(connectorId = emulator.connectorId, reason = Reason.Local)
        return emulator
    }

    fun stopTransactionOf(
        emulator: EmulatorHarness,
    ): JsonNode {
        return emulator.csms.lastOf("StopTransaction").shouldNotBeNull().payload
    }

    describe("a charge point with a plain OCPP meter") {

        it("reports the end reading and sends no transaction data") {
            val emulator = chargeAndStop(MeterType.OCPP)

            val stopTransaction = stopTransactionOf(emulator)
            stopTransaction.get("meterStop").asInt() shouldBe 3500
            stopTransaction.has("transactionData") shouldBe false
        }
    }

    describe("a charge point with an Eichrecht meter") {

        it("signs the charge's readings as OCMF in the transaction data") {
            val emulator = chargeAndStop(MeterType.Eichrecht)

            val transactionData = stopTransactionOf(emulator).get("transactionData")
            transactionData.size() shouldBe 1
            val sampledValue = transactionData.get(0).get("sampledValue").get(0)
            sampledValue.get("format").asString() shouldBe "SignedData"
            sampledValue.get("context").asString() shouldBe "Transaction.End"
            sampledValue.get("measurand").asString() shouldBe "Energy.Active.Import.Register"
            sampledValue.get("unit").asString() shouldBe "Wh"
            sampledValue.get("value").asString() shouldStartWith "OCMF|"
        }
    }

    describe("a charge point with a high precision meter") {

        it("sends the start meter reading with one decimal when the charge starts") {
            val emulator = EmulatorHarness.start(meterType = MeterType.OcppHighPrecision)
            emulator.csms.clear()

            emulator.engine.authorize(emulator.connectorId, "ABCD1234")

            val meterValues = emulator.csms.lastOf("MeterValues").shouldNotBeNull().payload
            meterValues.get("transactionId").asInt() shouldBe 1000
            val sampledValue = meterValues.get("meterValue").get(0).get("sampledValue").get(0)
            sampledValue.get("value").asString() shouldBe "0.1"
            sampledValue.get("context").asString() shouldBe "Transaction.Begin"
        }

        it("reports the start and end readings with one decimal in the transaction data") {
            val emulator = chargeAndStop(MeterType.OcppHighPrecision, startMeter = 1000.0, endMeter = 3500.0)

            val transactionData = stopTransactionOf(emulator).get("transactionData")
            transactionData.size() shouldBe 2

            val begin = transactionData.get(0).get("sampledValue").get(0)
            begin.get("context").asString() shouldBe "Transaction.Begin"
            begin.get("value").asString() shouldMatch oneDecimal
            begin.get("value").asString().toDouble() shouldBeIn 1000.0..1001.0

            val end = transactionData.get(1).get("sampledValue").get(0)
            end.get("context").asString() shouldBe "Transaction.End"
            end.get("value").asString() shouldMatch oneDecimal
            end.get("value").asString().toDouble() shouldBeIn 3500.0..3501.0
        }
    }
})
