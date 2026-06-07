package me.kellybecker.android.euchre.logic.poker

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
import me.kellybecker.android.euchre.logic.stdlib.WebSocket
import me.kellybecker.android.euchre.logic.stdlib.WSData

/**
 * pow
 * i: power to raise the integer to
 */
fun Int.pow(i: Int): Int = Math.pow(toDouble(), i.toDouble()).toInt()

/**
 * takeDown
 * t: range of object indices
 * d: remove down to number of objects
 * e: entropy in selecting the removed objects
 */
fun <T> MutableList<T>.takeDown(t: IntRange, d: Int = 3, e: Int = size): List<T> {
    val l = t.toMutableList()
    Log.d("SELECT", "$l")
    while(l.size > d) { l.remove(l.shuffled(Random(e)).random()) }
    return select(*l.toIntArray())
}

/**
 * takeDrop
 * t: range of object indices
 * d: remove number of objects
 * e: entropy for selecting removed objects
 */
fun <T> MutableList<T>.takeDrop(t: IntRange, d: Int = 0, e: Int = size): List<T> {
    val l = t.toMutableList()
    repeat(d) { l.remove(l.shuffled(Random(e)).random()) }
    return select(*l.toIntArray())
}

/**
 * takeDiscard
 * t: range of object indices
 * d: remove specific indice
 */
fun <T> MutableList<T>.takeDiscard(t: IntRange, vararg d: T): List<T> {
    val l = takeDrop(t).toMutableList()
    d.forEach{ l.remove(it) }
    return l
}

/**
 * select
 * i: selected indices
 */
fun <T> MutableList<T>.select(vararg i: Int): List<T> = i.map{
    Log.d("SELECT", "${it}: $this")
    get(it)
}

/**
 * prepend
 * e: prepend object to list
 */
infix fun <T> MutableList<T>.prepend(e: T): MutableList<T> = this.prepend(listOf(e))

/**
 * prepend
 * e: prepend collection of objects
 */
infix fun <T> MutableList<T>.prepend(e: Collection<T>): MutableList<T> {
    val tmp = buildList(this.size + e.size) {
        addAll(e)
        addAll(this@prepend)
    }

    return replace(tmp)
}

/**
 * replace
 * e: replace all list objects with the provided collection
 */
infix fun <T> MutableList<T>.replace(e: Collection<T>): MutableList<T> {
    removeAll{true}
    addAll(e)
    return this
}

/**
 * ShuffleA
 * Omni deal shuffler; Zipper shuffler
 *
 * s: number of split decks during shuffle
 * t: number of times to shuffle
 */
fun <T> MutableList<T>.shuffleA(s: Int = 2, t: Int = 1) {
    repeat(t) {
        val tmp: MutableList<MutableList<T>> = mutableListOf<MutableList<T>>()
        repeat(s) { tmp.add(mutableListOf<T>()) }
        forEachIndexed{ i, t -> tmp[i % s].add(t) }
        replace(tmp.flatten())
    }
}

/**
 * shuffleB
 * Outward slight shuffler
 *
 * s: Times to shuffle
 * t: Take number of cards during shuffle
 * d: Reduce number of cards to remain a shuffled card
 * r: Is this a recursive call (i.e. shuffleE)
 * e: Entropy used in random to select points in the deck
 */
fun <T> MutableList<T>.shuffleB(
    s: Int = (5..14).shuffled(Random(rand)).random(),
    t: Int = 4, d: Int = 3,
    r: Boolean = false,
    e: Int = size,
) {
    var c: Int = s
    while(c > 0) {
        val rnd = (0..(size - 1)).shuffled(Random(e)).random()
        val cnt = (1..t).shuffled(Random(e)).random()

        val tmp = if(rnd + cnt >= size) {
            takeDown(rnd..(size - 1), d)
        } else {
            takeDown(rnd..(rnd + cnt), d)
        }

        removeAll(tmp)
        // /|||||\\//||\
        if(c % 2 == 0) {
            addAll(tmp)
        } else {
            prepend(tmp)
        }

        if(!r) {
            shuffleE(c % 2, t, d, true, e)
        } else {
            break
        }

        c--
    }
}

/**
 * shuffleE
 * Inward slight shuffler
 *
 * s: Times to shuffle
 * t: Take number of cards during shuffle
 * d: Reduce number of cards to remain a shuffled card
 * r: Is this a recursive call (i.e. shuffleB)
 * e: Entropy used in random to select points in the deck
 */
fun <T> MutableList<T>.shuffleE(
    s: Int = (5..14).shuffled(Random(rand)).random(),
    t: Int = 4, d: Int = 3,
    r: Boolean = false,
    e: Int = size,
) {
    var c: Int = s
    while(c > 0) {
        var rnd = (0..(size - 1)).shuffled(Random(e)).random()
        val cnt = (1..t).shuffled(Random(e)).random()

        // /|||||\\//||\
        val i = if(c % 2 == 0) { size - cnt - 1 } else 0
        val tmp = takeDown(i..(i + cnt), d)
        removeAll(tmp)

        if(rnd >= size) rnd = size - 1
        replace(listOf(
            subList(0, rnd),
            tmp,
            subList(rnd, size),
        ).flatten())

        if(!r) {
            shuffleB(c % 2, t, d, true, e)
        } else {
            break
        }

        c--
    }
}

/**
 * shuffleV
 * Vortex Shuffler
 * 
 * t: Maximum number of card to shuffle at once
 * d: Reduce number of cards shuffled at once to increase entropy
 * e: Entropy for selecting random points in the deck
 */
fun <T> MutableList<T>.shuffleV(
    t: Int = 4, d: Int = 3,
    e: Int = size,
) {
    val tmp = mutableListOf<T>()
    var cycles = 0
    while(size > 0) {
        val rnd = (0..(size - 1)).shuffled(Random(e)).random()
        val cnt = (1..t).shuffled(Random(e)).random()

        val tmp2 = if(rnd + cnt >= size) {
            takeDown(rnd..(size - 1), d)
        } else {
            takeDown(rnd..(rnd + cnt), d)
        }

        removeAll(tmp2)
        // /|||||\\//||\
        if(cycles % 2 == 0) {
            tmp.addAll(tmp2)
        } else {
            tmp.prepend(tmp2)
        }

        cycles++
    }

    addAll(tmp)
}

/**
 * Constant for randomness of a poker deck
 */
const val rand: Int = 13 * 4

val scoreOrder: List<String> = listOf(
    "A",  "K",  "Q",  "J",  "10",  "9", "8", "7", "6", "5", "4", "3", "2"
)

fun scoreStack(cards: Stack, reverse: Boolean = false): Int {
    val tmpScoreOrder: List<String> = if(!reverse) {
        scoreOrder.asReversed()
    } else {
        scoreOrder.toList()
    }

    var handScore: Int = 0

    // Calculate hand and score.
    for((index, card) in cards.withIndex()) {
        val scoreCard = card.card
        val score = tmpScoreOrder.indexOf(scoreCard) 
        Log.d("POKER", "$card ($scoreCard): $score")
        handScore += score * 100.pow(index)
    }

    return handScore
}

/**
 * All the hands in the game, deck and kitty
 */
class Game {
    // Keep track of cards
    val deck: Deck = Deck()
    val hands: List<Hand> = listOf<Hand>(
        Hand(0), Hand(1), Hand(2), Hand(3),
    )

    // OpenHand
    var openHand: Boolean = false

    // Track the turn and dealer
    var turn: Int = 0
    var dealer: Int = 0
    var potHand: Int = 0
    var pot: Pot = Pot()

    // WebSockets
    val webSocket: WebSocket = WebSocket()
    var isHost: Pair<Int, Int> = Pair(-1, 0)
    val readyChecks: MutableList<Boolean> = mutableListOf(
        false, false, false, false
    )

    /**
     * Deal out the cards
     */
    fun deal() {
        var hand = dealer
        var loop = 0
        var dealt = false

        while(deck.size > 0 || !dealt) {
            if(hands[hand % hands.size].size < 5) {
                hands[hand % hands.size].add(deck.removeFirst())
            }

            val d = hands.map{it.size.equals(5)}
            if(d.size > 1 && !d.contains(false)) {
                dealt = true
            }

            if(deck.size < 1) {
                hands.map{it.size < 5}.forEachIndexed{ i, b -> 
                    if(b) { hands[i].discardHand(deck) }
                }
                
                dealt = true
            }
        }
    }

    suspend fun phaseReady() {
        when(isHost.second) {
            1 -> {
                // @BUG this runs all the players potentially out of order.
                // if a real client reserves player 1 and 3 it; the computer
                // will process 2 and 4 skipping 3.
                // since its just a ready check its probably okay
                hands.filter { it.playerType == 0 }.map {
                    wsSend(WSData(
                        playerID = it.hand,
                        methodID = "aiOverride",
                        boolean  = false,
                    ))
                }

                wsSend(WSData(
                    methodID = "phaseReady",
                    boolean   = true,
                ))
            }
            0 -> wsSend(WSData(
                methodID = "phaseReady",
                boolean   = true,
            ))
            -1 -> {
                val obj = webSocket.await(WSData(
                    playerAlt = webSocket.playerID,
                    playerID = isHost.first,
                    methodID = "phaseReady",
                    boolean = true,
                ), mapOf("boolean" to true))

                Log.d("POKER_READY", "Object: $obj")
            }
        }
    }

    fun _phaseShuffle(obj: WSData, msg: String = "_phaseShuffle"): WSData {
        deck.shuffleCards(obj.string)
        obj.stack = this.deck.toStack()
        Log.d("POKER_SHUFFLE", "Local Shuffle; WSData: $obj")
        return obj
    }

    suspend fun phaseShuffle(
        entropy: Int = rand,
        checkUser: suspend () -> String,
    ) {
        val obj = WSData(
            playerID = dealer % hands.size,
            methodID = "phaseShuffle"
        )

        Log.d("POKER_SHUFFLE", "PlayerType: ${hands[dealer % hands.size].playerType}")

        when(hands[dealer % 4].playerType) {
            0 -> wsSend(_phaseShuffle(obj.copy(string = listOf(
                "&", "Δ", "E", "☆", "⛧", "♡", "V", "%"
            ).shuffled(Random(entropy)).random())))
            1 -> wsSend(_phaseShuffle(obj.copy(string = checkUser())))
            else -> {
                val obj = webSocket.await(obj)
                Log.d("POKER_SHUFFLE", "Remote Shuffle; WSData: $obj")
                this.deck.fromStack(remove = true, obj.stack)
            }
        }

        Log.d("POKER_SHUFFLE", "Deck: ${this.deck}")
    }

    fun _phaseCut(obj: WSData, msg: String = "_phaseCut"): WSData {
        if(obj.boolean) {
            deck.cut()
            obj.stack = this.deck.toStack()
            Log.d("POKER_CUT", "Local Cut; WSData: $obj")
        }

        return obj
    }

    suspend fun phaseCut(
        entropy: Int = rand,
        checkUser: suspend () -> Boolean,
    ) {
        val obj = WSData(
            playerID = (dealer + 1) % hands.size,
            methodID = "phaseCut",
        )

        Log.d("POKER_CUT", "PlayerType: ${hands[(dealer + 1) % hands.size].playerType}")

        when(hands[(dealer + 1) % hands.size].playerType) {
            // AI Turn
            0 -> wsSend(_phaseCut(obj.copy(
                boolean = (0..1).shuffled(Random(entropy)).random() > 0,
            )))
            // Local Turn
            1 -> wsSend(_phaseCut(obj.copy(boolean = checkUser())))
            // Remote Turn
            else -> {
                val obj = webSocket.await(obj)
                Log.d("POKER_CUT", "Remote Cut; WSData: $obj")
                if(obj.boolean) this.deck.fromStack(remove = true, obj.stack)
            }
        }

        Log.d("POKER_CUT", "Deck: ${this.deck}")
    }

    fun _phaseDeal(obj: WSData): WSData {
        Log.d("PHASE_deal", "$this")
        obj.stack = this.hands[obj.playerAlt].toStack()
        return obj
    }

    suspend fun phaseDeal() {
        val obj = WSData(
            playerID = dealer % hands.size,
            methodID = "phaseDeal",
        )

        Log.d("POKER_DEAL", "PlayerType: ${hands[dealer % hands.size].playerType}")

        when(hands[dealer % hands.size].playerType) {
            // AI/Local Turn
            in 0..1 -> {
                webSocket.await(obj.copy(methodID = "@" + obj.methodID))
                this.deal()
                this.hands.forEach{ 
                    wsSend(_phaseDeal(obj.copy(playerAlt = it.hand)))
                }
                wsSend(obj.copy(boolean = true, stack = deck))
            }
            // Remote Turn
            else -> {
                webSocket.await(obj, mapOf("boolean" to true))
                Log.d("POKER_DEAL", "Remote Deal: Done")
            }
        }

        Log.d("POKER_DEAL", "Hand: ${this.hands[webSocket.playerID]}")
    }

    suspend fun phasePlay(checkUser: suspend () -> Stack) {
        while(potHand < hands.size) {
            Log.d("POKER_PLAY", "POT($potHand)")

            while (turn < hands.size) {
                var obj = WSData(
                    playerID = whoseTurn(),
                    methodID = "phasePlay",
                )

                Log.d("POKER_PLAY", "Player: ${whoseTurn()}")
                Log.d("POKER_PLAY", "PlayerType: ${hands[whoseTurn()].playerType}")

                obj = when(hands[whoseTurn()].playerType) {
                    0 -> wsSend(obj.copy(stack = hands[whoseTurn()].play(pot)))
                    1 -> wsSend(obj.copy(stack = checkUser()))
                    else -> webSocket.await(obj, mapOf("waiting" to true))
                }

                pot.play(hands[whoseTurn()], obj.stack)
                Log.d("POKER_PLAY", "Object: $obj")

                turn++
            }
            turn = 0

            // Discard played cards for reshuffle
            Log.d("POKER_DISCARD", "Pot Cards: ${pot.map{ it.value }}")
            Log.d("POKER_DISCARD", "deck(${deck.size}): $deck")
            deck.fromStack(remove = false, *pot.map{ it.value }.toTypedArray())

            // Remember who won which tricks
            hands[pot.winningHand()].pots.add(pot.bestStack())
            delay(1500)
            pot = Pot()
            potHand++
        }
        potHand = 0
    }

    suspend fun phaseRecollect() {
        Log.d("POKER_SCORING", "Score: ")
    }

    fun play() {
        println(this)
    }

    fun nextHand() {
        dealer++
        turn = 0

        Log.d("POKER_NEXT", "Deck(${deck.size}): $deck")

        deck.fromList(
            remove = true,
            // Prepend the remaining cards
            this.hands.flatten(),
            deck.toList(),
        )

        Log.d("POKER_NEXT", "Deck(${deck.size}): $deck")

        hands.forEach{ it.reset() }
    }

    fun reset() {
        nextHand()
        dealer = 0
    }

    fun wsMessage(data: WSData, relayed: Boolean = false) {
        when(data.methodID) {
            // Configure game to accept input from where...
            "aiOverride" -> hands[data.playerID].playerType = if(!relayed) {
                Log.d("WS", "Local User (false is AI): ${data.boolean}")
                if(data.boolean) { 1 } else { 0 }
            } else {
                Log.d("WS", "Remote Player")
                if(data.boolean) { -1 } else { 2 }
            }
            "claimHost" -> isHost = Pair(data.playerID, if(!relayed) {
                if(data.boolean) { 1 } else { 0 }
            } else {
                if(data.boolean) { -1 } else { 0 }
            })
            "#connect" -> {
                webSocket.launch {
                    delay(300)

                    // advertise our human
                    wsSend(WSData(
                        methodID = "aiOverride",
                        boolean = true,
                    ))

                    // Claim host or send out subsequently on new connection
                    if (isHost == Pair(-1, 0) || isHost == Pair(webSocket.playerID, 1)) {
                        wsSend(WSData(
                            methodID = "claimHost",
                            boolean = true,
                        ))
                    }
                }
            }

            "phaseDeal" -> if(!data.boolean) {
                this.hands[data.playerAlt].fromStack(remove = true, data.stack)
                val dest = if(relayed) { "Remote" } else { "Local" }
                Log.d("POKER_DEAL", "$dest Deal; WSData: $data")
            } else { this.deck.fromStack(remove = true, data.stack) }

            "phasePlay" -> {
                if(!data.waiting) {
                    val dest = if(relayed) { "Remote" } else { "Local" }
                    Log.d("POKER_PLAY", "$dest Play: $data")

                    webSocket.launch {
                        delay(300)
                        wsSend(data.copy(waiting = true), false)
                    }
                }
            }
        }
    }

    suspend fun wsSend(data: WSData, relay: Boolean = true): WSData {
        val data = webSocket.wrapPlayer(data)
        webSocket.wsMessage(data, relayed = false)
        return if(relay) webSocket.send(data)
        else data
    }

    fun readyCheck(playerID: Int, boolean: Boolean): Boolean {
        readyChecks[playerID] = boolean

        var areWeReady: Boolean = true
        readyChecks.forEachIndexed { index, b ->
            if(hands[index].playerType == 0) {
                areWeReady = areWeReady && true
            } else {
                if(index != isHost.first) areWeReady = areWeReady && b
            }
        }

        Log.d("EUCHRE_readyCheck", "$readyChecks = $areWeReady")

        return areWeReady
    }

    fun whoseTurn(offset: Int = 1): Int {
        return (dealer + turn + offset) % hands.size
    }

    override fun toString(): String {
        return "Deck: ${deck}\nHands: ${hands}\n"
    }
}

/**
 * Card object
 */
@Serializable
class Card(val suit: String, val card: String) {
    fun compareTo(b: Card): Int {
        val cardA = this.card
        val cardB = b.card

        println("\t${cardA}: ${scoreOrder.indexOf(cardA)}")
        println("\t${cardB}: ${scoreOrder.indexOf(cardB)}")

        val tmp = scoreOrder.indexOf(cardA).compareTo(
            scoreOrder.indexOf(cardB)
        )

        return when(tmp) {
            -1 -> 1
            1  -> -1
            else -> 0
        }
    }

    override operator fun equals(other: Any?): Boolean {
        return if(other is Card) {
            this.toString() == other.toString()
        } else {
            super.equals(other)
        }
    }

    override fun toString(): String {
        //return "\uD83C\uDCA1"
        return "${this.suit}${this.card}"
    }
}

@Serializable
class Pot : MutableMap<Int, Stack> by mutableMapOf() {
    fun winningHand(): Int {
        return bestPlay().first
    }

    fun bestStack(): Stack {
        return bestPlay().second
    }

    fun bestPlay(): Pair<Int, Stack> {
        val list = Collections.synchronizedMap(this).toMap().map {
            Pair(it.key, Pair(it.value, scoreStack(it.value)))
        }.sortedByDescending{it.second.second}.map {
            Pair(it.first, it.second.first)
        }

        return if(list.isEmpty()) {
            Log.e("BESTPLAY", "${this}\n${Throwable().stackTraceToString()}")
            Pair(-1, Stack())
        } else list.first()
    }

    fun play(hand: Int, stack: Stack): Stack? = put(hand, stack)
    fun play(hand: Hand, stack: Stack): Stack? = put(hand.hand, stack)

    override fun toString(): String {
        return toMap().toString()
    }
}

object CardSerializer : JsonContentPolymorphicSerializer<Card>(Card::class) {
    override fun selectDeserializer(element: JsonElement) = Card.serializer()
}

object StackSerializer : KSerializer<List<Card>> {
    private val builtIn: KSerializer<List<Card>> = ListSerializer(CardSerializer)

    override fun deserialize(decoder: Decoder): Stack {
        return Stack(builtIn.deserialize(decoder))
    }

    override val descriptor: SerialDescriptor = builtIn.descriptor

    override fun serialize(encoder: Encoder, value: List<Card>) {
        builtIn.serialize(encoder, value)
    }
}

/**
 * A stack of cards
 */
@Serializable(with = StackSerializer::class)
open class Stack() : MutableList<Card> by mutableListOf() {
    constructor(vararg ni: List<Card>) : this() {
        this.fromList(remove = true, *ni)
    }

    /**
     * Cut the stack of cards by a random amount
     */
    fun cut(cutFunc: (Int) -> Int = {
        ((it-3)..(it+2)).shuffled(Random(rand)).random()
    }) {
        val middle = size / 2
        val cutPnt = cutFunc(middle)
        Log.d("CUT", "Middle: ${middle}, Pnt: ${cutPnt}, List: ${toList()}")

        val newList = listOf(
            subList(0, cutPnt),
            subList(cutPnt, size),
        ).reversed().flatten()

        removeAll{true}
        addAll(newList)
    }

    // Empty the stack
    open fun reset() { removeAll{true} }

    // Best cards
    // @TODO Play best cards
    fun bestCards(): Stack {
        val tmp = Stack()
        tmp.addAll(this.sortedBy {
            scoreOrder.indexOf(it.card)
        })
        return tmp
    }

    // @TODO: Select shuffling technique?
    fun shuffleCards(
        strategy: String = listOf(
            "&", "Δ", "E", "☆", "⛧", "♡", "V", "%"
        ).shuffled(Random(rand)).random(),
        entropy: Int = rand,
    ) {
        when(strategy) {
            "&" -> shuffleA(2, (1..3).shuffled(Random(entropy)).random())
            "Δ" -> shuffleA(2, 2)
            "E" -> shuffleE()
            "☆" -> shuffleA(2, 3)
            "⛧" -> shuffleA(3, 1)
            "♡" -> shuffleB()
            "V" -> shuffleV()
            "%" -> shuffle()
        }
    }

    override fun toString(): String {
        return toMutableList().toString()
    }

    open fun fromStack(remove: Boolean, vararg ni: Stack): Stack {
        return fromList(remove, *ni.map{ it.toList() }.toTypedArray())
    }

    open fun fromList(remove: Boolean, vararg ni: List<Card>): Stack {
        this.removeAll{remove}
        this.addAll(ni.reduce{ acc, cards ->
            val acc = acc.toMutableList()
            acc.addAll(cards)
            acc.toList()
        })
        return this
    }

    open fun toStack(): Stack {
        return this
    }

    open fun toJSON(): String = Json.encodeToString(this)
    open fun fromJSON(txt: String) = fromStack(
        remove = true,
        Json.decodeFromString<Stack>(txt)
    )
}

class Hand(val hand: Int) : Stack() {
    var playerType: Int = 0
    val pots: MutableList<Stack> = mutableListOf()

    fun play(pot: Pot): Stack {
        val stack = this.bestCards()
        pot.play(hand, stack)
        return stack
    }

    fun discardHand(deck: Deck) {
        deck.addAll(this)
        this.removeAll{true}
    }
}

/**
 * Initialize a deck of cards
 */
@Serializable
class Deck(
    var name: String = "luckystar"
) : Stack() {
    init { reset() }

    constructor(context: Context, ni: String? = null) : this() {
        this.loadDeck(context, name)
    }

    override fun reset() {
        super.reset()

        for (suit in listOf("♠", "♥", "♣", "♦")) {
            for(card in listOf("A", "K", "Q", "J", "10", "9", "8", "7", "6", "5", "4", "3", "2")) {
                add(Card(suit, card))
            }
        }
    }

    fun saveDeck(context: Context, filename: String? = null) {
        if(size != 52) throw Exception("Wrong size deck: $size")
        if(filename != null) name = filename
        val filename = getFilename(name)
        val json = toJSON()

        Log.d("POKER_SAVEDECK", "Filename: $filename")
        Log.d("POKER_SAVEDECK", "JSON: $json")

        File(context.cacheDir, filename).writeText(json)
    }

    fun loadDeck(context: Context, filename: String? = null) {
        if(filename != null) name = filename

        val decks = context.cacheDir.list{ _, filename ->
            filename.startsWith(name)
        }.sorted()

        Log.d("POKER_LOADDECK", "Decks: $decks")

        if(decks.isNotEmpty()) {
            val file = File(context.cacheDir, decks.last())
            val json = file.readText()

            Log.d("POKER_LOADDECK", "JSON: $json")

            fromJSON(json)
            if(size != 25) throw Exception("Wrong file size: $size")

            Log.d("POKER_LOADDECK", "Deck: $this")
        }
    }

    fun getFilename(filename: String): String {
        //val datetime = (System.currentTimeMillis()/1000).toString()
        //val datahash = MessageDigest.getInstance("SHA-1")
        //    .digest(toString().toByteArray()).toString()

        //return "${filename}_${datetime}_${datahash}.deck"
        return "${filename}.deck"
    }

    override fun toString(): String {
        return "(${size}) ${super.toString()}"
    }
}

fun main() {
    val game = Game()
    for(i in (0..0)) {
        println("Game $i")
        game.deck.shuffleCards()
        game.deck.cut()
        game.deal()
        println(game)
        game.play()
        println(game)
        game.nextHand()
    }

    for(hand in game.hands) {
        println("${hand.hand}: ${hand.pots}")
    }
}
