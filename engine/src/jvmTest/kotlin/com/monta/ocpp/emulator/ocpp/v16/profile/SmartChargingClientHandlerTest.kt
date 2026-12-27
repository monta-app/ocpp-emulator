package com.monta.ocpp.emulator.ocpp.v16.profile

import com.monta.ocpp.emulator.chargepoint.transaction.entity.ChargePointTransactionDAO
import com.monta.ocpp.emulator.chargepoint.txdefault.entity.TxDefaultDAO
import com.monta.ocpp.emulator.testsupport.ChargePointFixtures
import com.monta.ocpp.emulator.testsupport.EmulatorHarness
import com.monta.ocpp.emulator.testsupport.EmulatorSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

class SmartChargingClientHandlerTest : EmulatorSpec({

    fun chargingProfileJson(
        purpose: String = "TxProfile",
        kind: String = "Absolute",
        transactionId: Int? = 1000,
        chargingProfileId: Int = 1,
        limit: Double = 6.0,
    ): String {
        val transactionField = if (transactionId == null) {
            ""
        } else {
            "\"transactionId\":$transactionId,"
        }
        return """{"chargingProfileId":$chargingProfileId,$transactionField"stackLevel":0,""" +
            """"chargingProfilePurpose":"$purpose","chargingProfileKind":"$kind",""" +
            """"chargingSchedule":{"chargingRateUnit":"A",""" +
            """"chargingSchedulePeriod":[{"startPeriod":0,"limit":$limit,"numberPhases":3}]}}"""
    }

    suspend fun setChargingProfile(
        emulator: EmulatorHarness,
        connectorId: Int,
        profileJson: String,
    ): String {
        val confirmation = emulator.csms.call(
            action = "SetChargingProfile",
            payloadJson = """{"connectorId":$connectorId,"csChargingProfiles":$profileJson}""",
        )
        return confirmation.get("status").asString()
    }

    fun storedProfileLimit(
        externalId: Int,
    ): Double? {
        return transaction {
            val stored = ChargePointTransactionDAO.all().single { chargePointTransaction ->
                chargePointTransaction.externalId == externalId
            }
            stored.chargingProfile?.chargingSchedule?.chargingSchedulePeriod?.single()?.limit
        }
    }

    describe("SetChargingProfile for a running charge") {

        it("attaches the profile to the charge it names") {
            val emulator = EmulatorHarness.start()
            emulator.engine.authorize(emulator.connectorId, "ABCD1234")

            setChargingProfile(emulator, connectorId = 1, profileJson = chargingProfileJson()) shouldBe "Accepted"

            storedProfileLimit(externalId = 1000) shouldBe 6.0
        }

        it("rejects a profile for a charge that is not running") {
            val emulator = EmulatorHarness.start()

            setChargingProfile(emulator, connectorId = 1, profileJson = chargingProfileJson()) shouldBe "Rejected"
        }

        it("rejects a profile for another charge point's charge and leaves that charge alone") {
            val emulator = EmulatorHarness.start()
            val otherChargePoint = ChargePointFixtures.newChargePoint(identity = "OTHER_001")
            ChargePointFixtures.startTransaction(
                chargePoint = otherChargePoint,
                connector = ChargePointFixtures.connectorOf(otherChargePoint),
                externalId = 2000,
            )

            setChargingProfile(
                emulator,
                connectorId = 1,
                profileJson = chargingProfileJson(transactionId = 2000),
            ) shouldBe "Rejected"

            storedProfileLimit(externalId = 2000).shouldBeNull()
        }

        it("rejects a TxProfile without a transaction id") {
            val emulator = EmulatorHarness.start()
            emulator.engine.authorize(emulator.connectorId, "ABCD1234")

            setChargingProfile(
                emulator,
                connectorId = 1,
                profileJson = chargingProfileJson(transactionId = null),
            ) shouldBe "Rejected"

            storedProfileLimit(externalId = 1000).shouldBeNull()
        }

        it("rejects a TxProfile sent to connector 0") {
            val emulator = EmulatorHarness.start()
            emulator.engine.authorize(emulator.connectorId, "ABCD1234")

            setChargingProfile(emulator, connectorId = 0, profileJson = chargingProfileJson()) shouldBe "Rejected"

            storedProfileLimit(externalId = 1000).shouldBeNull()
        }

        it("rejects a relative profile") {
            val emulator = EmulatorHarness.start()
            emulator.engine.authorize(emulator.connectorId, "ABCD1234")

            setChargingProfile(
                emulator,
                connectorId = 1,
                profileJson = chargingProfileJson(kind = "Relative"),
            ) shouldBe "Rejected"

            storedProfileLimit(externalId = 1000).shouldBeNull()
        }

        it("rejects a ChargePointMaxProfile") {
            val emulator = EmulatorHarness.start()
            emulator.engine.authorize(emulator.connectorId, "ABCD1234")

            setChargingProfile(
                emulator,
                connectorId = 1,
                profileJson = chargingProfileJson(purpose = "ChargePointMaxProfile"),
            ) shouldBe "Rejected"

            storedProfileLimit(externalId = 1000).shouldBeNull()
        }
    }

    describe("SetChargingProfile with a TxDefaultProfile") {

        it("stores a profile sent to connector 0") {
            val emulator = EmulatorHarness.start()

            setChargingProfile(
                emulator,
                connectorId = 0,
                profileJson = chargingProfileJson(purpose = "TxDefaultProfile", transactionId = null),
            ) shouldBe "Accepted"

            transaction { TxDefaultDAO.all().single().chargingProfileId } shouldBe 1
        }

        it("rejects a profile sent to a single connector") {
            val emulator = EmulatorHarness.start()

            setChargingProfile(
                emulator,
                connectorId = 1,
                profileJson = chargingProfileJson(purpose = "TxDefaultProfile", transactionId = null),
            ) shouldBe "Rejected"

            transaction { TxDefaultDAO.all().count() } shouldBe 0
        }

        it("rejects a relative profile") {
            val emulator = EmulatorHarness.start()

            setChargingProfile(
                emulator,
                connectorId = 0,
                profileJson = chargingProfileJson(purpose = "TxDefaultProfile", kind = "Relative", transactionId = null),
            ) shouldBe "Rejected"

            transaction { TxDefaultDAO.all().count() } shouldBe 0
        }
    }

    describe("ClearChargingProfile") {

        it("clears the profile off the charge running on the connector") {
            val emulator = EmulatorHarness.start()
            emulator.engine.authorize(emulator.connectorId, "ABCD1234")
            setChargingProfile(emulator, connectorId = 1, profileJson = chargingProfileJson())

            val confirmation = emulator.csms.call("ClearChargingProfile", """{"connectorId":1}""")

            confirmation.get("status").asString() shouldBe "Accepted"
            storedProfileLimit(externalId = 1000).shouldBeNull()
        }

        it("gives the connector its full power back") {
            val emulator = EmulatorHarness.start()
            transaction { emulator.chargePoint().getConnector(1).kw = 3.0 }

            emulator.csms.call("ClearChargingProfile", """{"connectorId":1}""")

            transaction { emulator.chargePoint().getConnector(1).kw } shouldBe (22.0 plusOrMinus 0.001)
        }

        it("removes the stored TxDefault profiles when no connector is named") {
            val emulator = EmulatorHarness.start()
            setChargingProfile(
                emulator,
                connectorId = 0,
                profileJson = chargingProfileJson(purpose = "TxDefaultProfile", transactionId = null),
            )

            val confirmation = emulator.csms.call("ClearChargingProfile", "{}")

            confirmation.get("status").asString() shouldBe "Accepted"
            transaction { TxDefaultDAO.all().count() } shouldBe 0
        }
    }

    describe("GetCompositeSchedule") {

        it("is rejected") {
            val emulator = EmulatorHarness.start()

            val confirmation = emulator.csms.call("GetCompositeSchedule", """{"connectorId":1,"duration":60}""")

            confirmation.get("status").asString() shouldBe "Rejected"
        }
    }
})
