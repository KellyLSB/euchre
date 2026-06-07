package me.kellybecker.android.euchre.logic.stdlib

import android.content.Context
import android.util.Log
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.http.HttpMethod
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encodeToString
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonContentPolymorphicSerializer
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.net.URI
import java.util.Collections
import kotlin.random.Random
import me.kellybecker.android.euchre.logic.poker.Stack
import me.kellybecker.android.euchre.logic.poker.Pot
import me.kellybecker.android.euchre.logic.poker.Card


@Serializable
data class WSData(
    val methodID: String,
    val playerID: Int = -1,
    val playerAlt: Int = -1,
    val roomID: String = "",
    val loopback: Boolean = false,
    val relayed: Boolean = false,
    val waiting: Boolean = false,
    var boolean: Boolean = false,
    var string: String = "",
    var stack: Stack = Stack(),
    var pot: Pot = Pot(),
    var card: Card = Card("", ""),
)

class WebSocket {
    val client: HttpClient = HttpClient {
        install(WebSockets)
    }

    lateinit var wsURI: URI
    lateinit var session: DefaultClientWebSocketSession
    lateinit var receiverJob: Job

    var playerID: Int = -1
    lateinit var roomID: String

    val receiverFunc = mutableListOf<suspend (WSData, Boolean) -> Unit>()
    val receiverFlow = MutableSharedFlow<WSData>()
    val closingFunc  = mutableListOf<suspend (Boolean) -> Unit>()

    fun setURI(uri: URI = URI("")) {
        wsURI = if(uri.toString() == "") {
            URI("ws://10.0.2.2:8080/ws")
        } else {
            uri
        }

        println("Host: ${wsURI.host}")
        println("Port: ${wsURI.port}")
        println("Path: ${wsURI.path}")
    }

    suspend fun connect(uri: URI = URI("")) {
        setURI(uri)
        close()

        session = client.webSocketSession(
            method = HttpMethod.Get,
            host = wsURI.host,
            port = wsURI.port,
            path = wsURI.path
        )

        // Register room with the server by sending #connect
        send(WSData(methodID = "#connect"))

        onReceive { _: String, obj: WSData ->
            wsMessage(obj, obj.relayed)
        }
    }

    private suspend fun onReceive(block: suspend (txt: String) -> Unit) {
        receiverJob = session.launch {
            session.incoming.consumeEach {
                when (it) {
                    is Frame.Text -> {
                        val txt: String = it.readText()
                        Log.d("WS_RECEIVE", "Incoming: $txt")
                        block(txt)
                    }

                    is Frame.Close -> {
                        close()
                        Log.d("WS_RECEIVE", "Frame Close")
                    }

                    is Frame.Ping -> {
                        Log.d("WS_RECEIVE", "PING")
                    }

                    is Frame.Pong -> {
                        Log.d("WS_RECEIVE", "PONG")
                    }

                    is Frame.Binary -> {
                        /*no implement*/
                    }
                }
            }
        }
    }

    private suspend fun onReceive(block: suspend (txt: String, obj: WSData) -> Unit) {
        onReceive { txt: String ->
            try {
                val obj = Json.decodeFromString<WSData>(txt)
                Log.d("WS_RECEIVE", "Object:\n\t$obj")
                block(txt, obj.copy(relayed = true))
            } catch(e: Throwable) {
                Log.e("WS_RECEIVE", "$e")
            }
        }
    }

    fun isInitialized(): Boolean = this::session.isInitialized
    fun isConnected(): Boolean {
        if(isInitialized()) return session.isActive
        return false
    }

    suspend fun close() {
        Log.d("WS_CLOSE", "Closed Websocket Connection...")
        if(this::receiverJob.isInitialized) {
            receiverJob.cancel(
                message = "Closed by Client"
            )
        }

        if(isConnected()) {
            session.close(CloseReason(
                CloseReason.Codes.GOING_AWAY,
                "Closed by Client"
            ))
        }

        closingFunc.forEach{ it(isConnected()) }
    }

    suspend fun wsMessage(obj: WSData, relayed: Boolean = true) {
        receiverFlow.emit(obj.copy(relayed = relayed))
        receiverFunc.forEach{ it(obj, relayed) }
    }
    fun onMessage(onMsg: (it: WSData, relayed: Boolean) -> Unit) = receiverFunc.add(onMsg)
    fun onClose(onCls: (Boolean) -> Unit) = closingFunc.add(onCls)

    fun launch(block: suspend CoroutineScope.() -> Unit) {
        if(isConnected()) session.launch(block = block)
    }

    suspend fun await(
        fi: WSData,
        en: Map<String, Any?> = mapOf(),
    ): WSData {
        if(!isConnected()) return fi

        if(fi.methodID.substring(0, 1) != "@") send(fi.copy(methodID = "@" + fi.methodID))

        Log.d("WS_AWAIT", "Waiting for response... [${fi.methodID}:$en]")

        val obj = receiverFlow.filter {
            fi.playerID == it.playerID && fi.methodID == it.methodID
        }.filter {
            en.isEmpty() || en.map { m ->
                when (m.key) {
                    "playerAlt" -> it.playerAlt == m.value
                    "boolean" -> it.boolean == m.value
                    else -> true
                }
            }.reduce{ acc, b -> acc && b }
        }.first()

        Log.d("WS_AWAIT", "Object: $obj")

        return obj
    }

    fun wrapPlayer(obj: WSData): WSData {
        return obj.copy(
            playerID = if(obj.playerID < 0) {
                this.playerID
            } else {
                obj.playerID
            }
        )
    }

    suspend fun send(obj: WSData): WSData {
        Log.d("WS_SEND", "Object: $obj")
        val txt = Json.encodeToString(obj.copy(
            roomID = roomID, relayed = false,
        ))
        Log.d("WS_SEND", "Message: $txt")

        if(isInitialized()) {
            if(session.isActive) {
                session.send(Frame.Text(txt))
            } else {
                Log.d("WS_SEND", "Client Unconnected")
            }
        } else {
            Log.e("WS_SEND", "Client Uninitialized")
        }

        return obj
    }
}