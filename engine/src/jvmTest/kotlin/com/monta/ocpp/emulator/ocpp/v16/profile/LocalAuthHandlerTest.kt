package com.monta.ocpp.emulator.ocpp.v16.profile

import com.monta.ocpp.emulator.testsupport.EmulatorHarness
import com.monta.ocpp.emulator.testsupport.EmulatorSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

class LocalAuthHandlerTest : EmulatorSpec({

    suspend fun localListVersion(
        emulator: EmulatorHarness,
    ): Int {
        return emulator.csms.call("GetLocalListVersion", "{}").get("listVersion").asInt()
    }

    fun storedTokens(
        emulator: EmulatorHarness,
    ): Set<String> {
        return transaction { emulator.chargePoint().localAuthList.tokens.toSet() }
    }

    describe("SendLocalList and GetLocalListVersion") {

        it("reports version 1 before the CSMS has sent a list") {
            val emulator = EmulatorHarness.start()

            localListVersion(emulator) shouldBe 1
        }

        it("replaces the list on a full update and reports its version") {
            val emulator = EmulatorHarness.start()

            val confirmation = emulator.csms.call(
                "SendLocalList",
                """{"listVersion":7,"updateType":"Full","localAuthorizationList":[""" +
                    """{"idTag":"TAG1","idTagInfo":{"status":"Accepted"}},""" +
                    """{"idTag":"TAG2","idTagInfo":{"status":"Accepted"}}]}""",
            )

            confirmation.get("status").asString() shouldBe "Accepted"
            storedTokens(emulator) shouldContainExactlyInAnyOrder listOf("TAG1", "TAG2")
            localListVersion(emulator) shouldBe 7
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

            storedTokens(emulator) shouldContainExactlyInAnyOrder listOf("TAG3")
            localListVersion(emulator) shouldBe 2
        }

        it("empties the list on a full update without tokens") {
            val emulator = EmulatorHarness.start()
            emulator.csms.call(
                "SendLocalList",
                """{"listVersion":1,"updateType":"Full","localAuthorizationList":[""" +
                    """{"idTag":"TAG1","idTagInfo":{"status":"Accepted"}}]}""",
            )

            emulator.csms.call("SendLocalList", """{"listVersion":3,"updateType":"Full"}""")

            storedTokens(emulator) shouldBe emptySet()
            localListVersion(emulator) shouldBe 3
        }
    }
})
