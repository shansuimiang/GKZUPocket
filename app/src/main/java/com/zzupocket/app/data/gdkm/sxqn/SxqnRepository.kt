package com.zzupocket.app.data.gdkm.sxqn

import com.zzupocket.app.core.AppError
import com.zzupocket.app.data.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 十项全能票据只保存在内存；门户或账号改变后绝不复用旧票据。 */
class SxqnRepository(
    private val auth: AuthRepository,
    private val client: SxqnClient,
) {
    private data class CachedTicket(
        val portalCookie: String,
        val account: String,
        val ticket: SxqnTicket,
    )

    private val mutex = Mutex()
    private var cached: CachedTicket? = null

    suspend fun report(): SxqnReport = withTicket { ticket, account -> client.report(ticket, account) }

    suspend fun scores(): List<SxqnScore> = withTicket { ticket, _ -> client.scores(ticket) }

    suspend fun dynamics(): List<SxqnDynamic> = withTicket { ticket, _ -> client.dynamics(ticket) }

    suspend fun activities(): List<SxqnActivity> = withTicket { ticket, _ -> client.activities(ticket) }

    private suspend fun <T> withTicket(
        block: (SxqnTicket, String) -> T,
    ): T = withContext(Dispatchers.IO) {
        val account = auth.currentAccount()?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw AppError.ReLoginRequired("请先登录学校账号")
        auth.withPortalSession { portalCookie ->
            mutex.withLock {
                var current = cached
                    ?.takeIf {
                        it.portalCookie == portalCookie && it.account == account && !it.ticket.expired
                    }
                    ?.ticket
                    ?: client.login(portalCookie).also { ticket ->
                        cached = CachedTicket(portalCookie, account, ticket)
                    }
                try {
                    block(current, current.stuCard ?: account)
                } catch (e: AppError.ReLoginRequired) {
                    // 十项全能会话通常比门户会话先过期，先只换新票据，避免重复账密登录。
                    current = client.login(portalCookie).also { ticket ->
                        cached = CachedTicket(portalCookie, account, ticket)
                    }
                    block(current, current.stuCard ?: account)
                }
            }
        }
    }
}
