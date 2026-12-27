package com.monta.ocpp.emulator.ocpp.v16.profile

import com.monta.library.ocpp.v16.core.ChargePointStatus
import com.monta.library.ocpp.v16.core.Reason
import com.monta.library.ocpp.v16.firmware.FirmwareStatusNotificationStatus
import com.monta.ocpp.emulator.chargepoint.transaction.entity.ChargePointTransactionDAO
import com.monta.ocpp.emulator.testsupport.ChargePointFixtures
import com.monta.ocpp.emulator.testsupport.EmulatorHarness
import com.monta.ocpp.emulator.testsupport.EmulatorSpec
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import tools.jackson.databind.JsonNode
import kotlin.time.Duration.Companion.seconds

class CoreClientHandlerTest : EmulatorSpec({

    fun putFirmwareUpdateInProgress(
        emulator: EmulatorHarness,
    ) {
        transaction {
            emulator.chargePoint().firmwareStatus = FirmwareStatusNotificationStatus.Downloading
        }
    }

    fun statusOf(
        confirmation: JsonNode,
    ): String {
        return confirmation.get("status").asString()
    }

    fun configurationKeysOf(
        confirmation: JsonNode,
    ): List<String> {
        val configurationKeys = confirmation.get("configurationKey")
        return (0 until configurationKeys.size()).map { index ->
            configurationKeys.get(index).get("key").asString()
        }
    }

    describe("ChangeAvailability") {

        it("takes a single connector out of service") {
            val emulator = EmulatorHarness.start()
            emulator.csms.clear()

            val confirmation = emulator.csms.call(
                "ChangeAvailability",
                """{"connectorId":1,"type":"Inoperative"}""",
            )

            statusOf(confirmation) shouldBe "Accepted"
            eventually(10.seconds) {
                val statusNotification = emulator.csms.lastOf("StatusNotification").shouldNotBeNull()
                statusNotification.payload.get("connectorId").asInt() shouldBe 1
                statusNotification.payload.get("status").asString() shouldBe "Unavailable"
            }
        }

        it("brings the whole charge point into service on connector 0") {
            val emulator = EmulatorHarness.start()
            emulator.csms.clear()

            val confirmation = emulator.csms.call(
                "ChangeAvailability",
                """{"connectorId":0,"type":"Operative"}""",
            )

            statusOf(confirmation) shouldBe "Accepted"
            eventually(10.seconds) {
                val statusNotification = emulator.csms.lastOf("StatusNotification").shouldNotBeNull()
                statusNotification.payload.get("connectorId").asInt() shouldBe 0
                statusNotification.payload.get("status").asString() shouldBe "Available"
                transaction { emulator.chargePoint().status } shouldBe ChargePointStatus.Available
            }
        }

        it("is rejected while a firmware update runs") {
            val emulator = EmulatorHarness.start()
            putFirmwareUpdateInProgress(emulator)

            val confirmation = emulator.csms.call(
                "ChangeAvailability",
                """{"connectorId":1,"type":"Inoperative"}""",
            )

            statusOf(confirmation) shouldBe "Rejected"
        }
    }

    describe("GetConfiguration") {

        it("returns every key when the CSMS names none") {
            val emulator = EmulatorHarness.start()

            val confirmation = emulator.csms.call("GetConfiguration", "{}")

            val keys = configurationKeysOf(confirmation)
            keys shouldContain "HeartbeatInterval"
            keys shouldContain "MeterValueSampleInterval"
            keys.size shouldBe transaction { emulator.chargePoint().configuration.size }
        }

        it("returns only the named keys and lists the ones it does not know") {
            val emulator = EmulatorHarness.start()

            val confirmation = emulator.csms.call(
                "GetConfiguration",
                """{"key":["HeartbeatInterval","NoSuchKey"]}""",
            )

            configurationKeysOf(confirmation) shouldContainExactly listOf("HeartbeatInterval")
            val unknownKeys = confirmation.get("unknownKey")
            (0 until unknownKeys.size()).map { index -> unknownKeys.get(index).asString() } shouldContainExactly
                listOf("NoSuchKey")
        }
    }

    describe("ClearCache") {

        it("is rejected") {
            val emulator = EmulatorHarness.start()

            statusOf(emulator.csms.call("ClearCache", "{}")) shouldBe "Rejected"
        }
    }

    describe("DataTransfer") {

        it("shows a Monta display message on the charge point's screen") {
            val emulator = EmulatorHarness.start()

            val confirmation = emulator.csms.call(
                "DataTransfer",
                """{"vendorId":"com.monta","messageId":"SoC","data":"80"}""",
            )

            statusOf(confirmation) shouldBe "Accepted"
            transaction { emulator.chargePoint().displayText.split("\n")[4] } shouldBe "Battery at: 80%"
        }

        it("rejects a message from another vendor") {
            val emulator = EmulatorHarness.start()

            val confirmation = emulator.csms.call(
                "DataTransfer",
                """{"vendorId":"com.example","messageId":"SoC","data":"80"}""",
            )

            statusOf(confirmation) shouldBe "Rejected"
            transaction { emulator.chargePoint().displayText } shouldBe "\n\n\n\n"
        }
    }

    describe("RemoteStartTransaction") {

        it("is rejected without a connector") {
            val emulator = EmulatorHarness.start()

            val confirmation = emulator.csms.call("RemoteStartTransaction", """{"idTag":"REMOTE01"}""")

            statusOf(confirmation) shouldBe "Rejected"
            emulator.csms.countOf("Authorize") shouldBe 0
        }

        it("is rejected for a connector the charge point does not have") {
            val emulator = EmulatorHarness.start()

            val confirmation = emulator.csms.call(
                "RemoteStartTransaction",
                """{"connectorId":5,"idTag":"REMOTE01"}""",
            )

            statusOf(confirmation) shouldBe "Rejected"
            emulator.csms.countOf("Authorize") shouldBe 0
        }

        it("is rejected while a firmware update runs") {
            val emulator = EmulatorHarness.start()
            putFirmwareUpdateInProgress(emulator)

            val confirmation = emulator.csms.call(
                "RemoteStartTransaction",
                """{"connectorId":1,"idTag":"REMOTE01"}""",
            )

            statusOf(confirmation) shouldBe "Rejected"
            emulator.csms.countOf("Authorize") shouldBe 0
        }
    }

    describe("RemoteStopTransaction") {

        it("is rejected for a transaction the charge point does not know") {
            val emulator = EmulatorHarness.start()

            val confirmation = emulator.csms.call("RemoteStopTransaction", """{"transactionId":9999}""")

            statusOf(confirmation) shouldBe "Rejected"
        }

        it("is rejected for another charge point's charge and leaves it running") {
            val emulator = EmulatorHarness.start()
            val otherChargePoint = ChargePointFixtures.newChargePoint(identity = "OTHER_001")
            ChargePointFixtures.startTransaction(
                chargePoint = otherChargePoint,
                connector = ChargePointFixtures.connectorOf(otherChargePoint),
                externalId = 2000,
            )

            val confirmation = emulator.csms.call("RemoteStopTransaction", """{"transactionId":2000}""")

            statusOf(confirmation) shouldBe "Rejected"
            emulator.csms.countOf("StopTransaction") shouldBe 0
            transaction {
                ChargePointTransactionDAO.all().single { chargePointTransaction ->
                    chargePointTransaction.externalId == 2000
                }.endTime
            }.shouldBeNull()
        }

        it("is rejected for a charge that already ended") {
            val emulator = EmulatorHarness.start()
            emulator.engine.authorize(emulator.connectorId, "ABCD1234")
            emulator.engine.stopTransaction(connectorId = emulator.connectorId, reason = Reason.Local)
            emulator.csms.clear()

            val confirmation = emulator.csms.call("RemoteStopTransaction", """{"transactionId":1000}""")

            statusOf(confirmation) shouldBe "Rejected"
            emulator.csms.countOf("StopTransaction") shouldBe 0
        }
    }

    describe("Reset") {

        it("is accepted") {
            val emulator = EmulatorHarness.start()

            statusOf(emulator.csms.call("Reset", """{"type":"Soft"}""")) shouldBe "Accepted"
        }

        it("is rejected while a firmware update runs") {
            val emulator = EmulatorHarness.start()
            putFirmwareUpdateInProgress(emulator)

            statusOf(emulator.csms.call("Reset", """{"type":"Hard"}""")) shouldBe "Rejected"
        }
    }

    describe("UnlockConnector") {

        it("unlocks the connector and stops the charge running on it") {
            val emulator = EmulatorHarness.start()
            emulator.engine.authorize(emulator.connectorId, "ABCD1234")
            transaction { emulator.chargePoint().getConnector(1).locked = true }
            emulator.csms.clear()

            val confirmation = emulator.csms.call("UnlockConnector", """{"connectorId":1}""")

            statusOf(confirmation) shouldBe "Unlocked"
            transaction { emulator.chargePoint().getConnector(1).locked } shouldBe false
            emulator.csms.lastOf("StopTransaction").shouldNotBeNull().payload.get("reason").asString() shouldBe
                "UnlockCommand"
            transaction {
                val stored = ChargePointTransactionDAO.all().single()
                stored.endReason shouldBe Reason.UnlockCommand
                stored.endReasonDescription shouldBe "Connector was unlocked"
            }
        }

        it("does not support unlocking connector 0") {
            val emulator = EmulatorHarness.start()
            emulator.engine.authorize(emulator.connectorId, "ABCD1234")
            emulator.csms.clear()

            val confirmation = emulator.csms.call("UnlockConnector", """{"connectorId":0}""")

            statusOf(confirmation) shouldBe "NotSupported"
            emulator.csms.countOf("StopTransaction") shouldBe 0
        }
    }

    describe("ChangeConfiguration") {

        it("stores a new AuthorizationKey as the charge point's password") {
            val emulator = EmulatorHarness.start()

            val confirmation = emulator.csms.call(
                "ChangeConfiguration",
                """{"key":"AuthorizationKey","value":"0123456789abcdef"}""",
            )

            statusOf(confirmation) shouldBe "Accepted"
            transaction { emulator.chargePoint().basicAuthPassword } shouldBe "0123456789abcdef"
        }

        it("rejects a key the charge point does not know") {
            val emulator = EmulatorHarness.start()
            val configurationBefore = transaction { emulator.chargePoint().configuration.toMap() }

            val confirmation = emulator.csms.call(
                "ChangeConfiguration",
                """{"key":"NoSuchKey","value":"1"}""",
            )

            statusOf(confirmation) shouldBe "Rejected"
            transaction { emulator.chargePoint().configuration.toMap() } shouldBe configurationBefore
        }

        it("starts a free charge on a connector waiting for one when free charging is switched on") {
            val emulator = EmulatorHarness.start()
            ChargePointFixtures.setConnectorState(ChargePointFixtures.connectorOf(emulator.chargePoint())) {
                status = ChargePointStatus.Preparing
            }

            val confirmation = emulator.csms.call(
                "ChangeConfiguration",
                """{"key":"FreeCharging","value":"true"}""",
            )

            statusOf(confirmation) shouldBe "Accepted"
            transaction { emulator.chargePoint().configuration.freeCharging } shouldBe true
            emulator.csms.lastOf("StartTransaction").shouldNotBeNull().payload.get("idTag").asString() shouldBe
                "FFFFFFFF"
            transaction { ChargePointTransactionDAO.all().single().idTag } shouldBe "FFFFFFFF"
        }

        it("stops running charges when free charging is switched off") {
            val emulator = EmulatorHarness.start()
            emulator.engine.authorize(emulator.connectorId, "ABCD1234")

            val confirmation = emulator.csms.call(
                "ChangeConfiguration",
                """{"key":"FreeCharging","value":"false"}""",
            )

            statusOf(confirmation) shouldBe "Accepted"
            transaction {
                val stored = ChargePointTransactionDAO.all().single()
                stored.endTime.shouldNotBeNull()
                stored.endReason shouldBe Reason.DeAuthorized
            }
        }
    }

    describe("SendLocalList and GetLocalListVersion") {

        it("replaces the list on a full update and reports its version") {
            val emulator = EmulatorHarness.start()

            val confirmation = emulator.csms.call(
                "SendLocalList",
                """{"listVersion":7,"updateType":"Full","localAuthorizationList":[""" +
                    """{"idTag":"TAG1","idTagInfo":{"status":"Accepted"}},""" +
                    """{"idTag":"TAG2","idTagInfo":{"status":"Accepted"}}]}""",
            )

            statusOf(confirmation) shouldBe "Accepted"
            transaction { emulator.chargePoint().localAuthList.tokens } shouldContainExactlyInAnyOrder
                listOf("TAG1", "TAG2")
            emulator.csms.call("GetLocalListVersion", "{}").get("listVersion").asInt() shouldBe 7
        }

        it("adds and removes single tokens on a differential update") {
            val emulator = EmulatorHarness.start()
            emulator.csms.call(
                "SendLocalList",
                """{"listVersion":1,"updateType":"Full","localAuthorizationList":[""" +
                    """{"idTag":"TAG1","idTagInfo":{"status":"Accepted"}}]}""",
            )

            emulator.csms.call(
                "SendLocalList",
                """{"listVersion":2,"updateType":"Differential","localAuthorizationList":[""" +
                    """{"idTag":"TAG1"},{"idTag":"TAG3","idTagInfo":{"status":"Accepted"}}]}""",
            )

            transaction { emulator.chargePoint().localAuthList.tokens } shouldContainExactlyInAnyOrder listOf("TAG3")
            emulator.csms.call("GetLocalListVersion", "{}").get("listVersion").asInt() shouldBe 2
        }
    }
})
