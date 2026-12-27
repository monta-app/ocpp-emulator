package com.monta.ocpp.emulator.ocpp.v16.profile

import com.monta.library.ocpp.common.session.OcppSession
import com.monta.library.ocpp.v16.localauth.GetLocalListVersionConfirmation
import com.monta.library.ocpp.v16.localauth.GetLocalListVersionRequest
import com.monta.library.ocpp.v16.localauth.LocalListClientProfile
import com.monta.library.ocpp.v16.localauth.SendLocalListConfirmation
import com.monta.library.ocpp.v16.localauth.SendLocalListRequest
import com.monta.ocpp.emulator.chargepoint.core.model.LocalAuthList
import com.monta.ocpp.emulator.chargepoint.core.service.ChargePointService
import com.monta.ocpp.emulator.platform.util.injectAnywhere
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import javax.inject.Singleton

@Singleton
class LocalAuthHandler : LocalListClientProfile.Listener {

    private val chargePointService: ChargePointService by injectAnywhere()

    override suspend fun getLocalListVersion(
        ocppSessionInfo: OcppSession.Info,
        request: GetLocalListVersionRequest,
    ): GetLocalListVersionConfirmation {
        val chargePoint = chargePointService.getByIdentity(ocppSessionInfo.identity)
        return GetLocalListVersionConfirmation(
            listVersion = chargePoint.localAuthList.version,
        )
    }

    override suspend fun sendLocalList(
        ocppSessionInfo: OcppSession.Info,
        request: SendLocalListRequest,
    ): SendLocalListConfirmation {
        val chargePoint = chargePointService.getByIdentity(ocppSessionInfo.identity)

        transaction {
            val tokens = chargePoint.localAuthList.tokens.toMutableSet()

            when (request.updateType) {
                SendLocalListRequest.UpdateType.Differential -> {
                    request.localAuthorizationList?.forEach { token ->
                        if (token.idTagInfo == null) {
                            tokens.remove(token.idTag)
                        } else {
                            tokens.add(token.idTag)
                        }
                    }
                }

                SendLocalListRequest.UpdateType.Full -> {
                    tokens.clear()
                    request.localAuthorizationList?.let { tokenList ->
                        tokens.addAll(tokenList.map { token -> token.idTag })
                    }
                }
            }

            chargePoint.localAuthList = LocalAuthList(
                version = request.listVersion,
                tokens = tokens,
            )
        }

        return SendLocalListConfirmation(
            status = SendLocalListConfirmation.Status.Accepted,
        )
    }
}
