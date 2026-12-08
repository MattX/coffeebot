package coffeebot.commands

import coffeebot.database.*
import coffeebot.message.Valid
import org.jetbrains.exposed.sql.ResultRow
import java.lang.NumberFormatException
import java.lang.StringBuilder

private val coffeeRegex = Regex("(a|one|two|three|[1-7])(?: cups?(?: of)?)?(?: coffees?)?")
private val betRegex = Regex("!bet $coffeeRegex (?:to $coffeeRegex )?that (.+)")
private val adjudicateRegex = Regex("!adjudicate ([0-9]+) ([A-Za-z]+)")

private const val coffeeSuffix = "cups of coffee"

data class Coffee(val num: Int) {
    override fun toString(): String {
        return when (num) {
            1 -> "a cup of coffee"
            else -> "$num $coffeeSuffix"
        }
    }
}

val bet = Command("!bet", "Initiate a coffee bet") { message ->
    if (message.contents == "!bet show_regex") {
        message.reply("Regex: $betRegex")
        return@Command
    }
    val groups = betRegex.matchEntire(message.contents)?.groupValues
    if (groups == null) {
        message.reply("Invalid Syntax. Try \"!bet [1-7] to [1-7]" +
                " cups of coffee that X\", or type !bet show_regex")
        return@Command
    }

    fun String.toCoffee(): Coffee {
        return Coffee(when (this) {
            "a", "one"-> 1
            "two" -> 2
            "three" -> 3
            else -> this.toInt()
        })
    }

    val coffee1 = groups[1].toCoffee()
    val coffee2 = if (groups[2].isEmpty()) {
        coffee1
    } else {
        groups[2].toCoffee()
    }

    val terms = groups[3]


    val requester = message.user.name
    val id = proposeWager(requester, coffee1.num, coffee2.num, terms)

    message.reply("Type !accept $id to accept ${message.user.getMentionString()}'s bet")
}

val cancel = commandWithId("!cancel", "Cancel a bet") { message, id ->
    if (cancelWager(message.user.name, id) is Result.Success) {
        message.reply("$id successfully cancelled!\n${message.user.getMentionString()}")
    } else {
        message.reply("Couldn't cancel request")
    }
}

val accept = commandWithId("!accept", "Accept a bet") { message, id ->
    if (acceptWager(message.user.name, id) is Result.Success) {
        message.reply("Congrats ${message.user.getMentionString()}! You accepted $id")
    } else {
        message.reply("Failed to accept $id, noob")
    }
}

val adjudicate = Command("!adjudicate", "Adjudicate a bet. !adjudicate ID WINNER") {message ->
    val groups = adjudicateRegex.matchEntire(message.contents)?.groupValues

    if (groups == null) {
        message.reply("Expecting !adjudicate ID WINNER")
        return@Command
    }
    val parts = message.contents.split(" ")
    if (parts.size != 3) {
        message.reply("Requires 2 args: ID WINNER")
    }

    val id = groups[1].toIntOrNull()
    if (id == null) {
        message.reply("Error parsing id")
        return@Command
    }
    val winner = groups[2]

    if (adjudicateWager(id, winner) == Result.Success) {
        message.reply("$winner has won $id")
    } else {
        message.reply("Failed to adjudicate bet $id")
    }
}

val list = Command("!list", "List bets") { message ->

    fun formatBet(row: ResultRow): String {
        val betString = StringBuilder()

        val id = row[CoffeeWager.id]
        val person1 = row[CoffeeWager.person1]
        betString.append("    $id. `$person1` ")


        val person2 = row[CoffeeWager.person2]
        val state = row[CoffeeWager.state]
        if (state == WagerState.Proposed) {
            betString.append("wants to bet ")
        } else {
            betString.append("bet `$person2` ")
        }

        val bet1 = Coffee(row[CoffeeWager.coffees1])
        val bet2 = Coffee(row[CoffeeWager.coffees2])
        betString.append("__$bet1")
        if (bet1 != bet2) {
            betString.append(" to $bet2")
        }
        betString.append("__ ")

        val terms = row[CoffeeWager.terms]
        betString.append("that __***$terms***__")

        val res = betString.toString()
        val winner = row[CoffeeWager.winner]
        return if (state == WagerState.Completed && winner != null) {
            res.replace(winner, "$winner (winner)")
        } else {
            res
        }
    }

    fun formatRows(name: String, rows: List<ResultRow>): String {
        val rowStr = rows.joinToString("\n") {
            formatBet(it)
        }
        return "$name (${rows.size}):\n$rowStr\n"
    }

    val reply = StringBuilder()
    reply.append(formatRows("Proposals", getProposals()))
    reply.append(formatRows("Active", getActiveWagers()))
    reply.append(formatRows("Completed", getCompletedWagers()))
    reply.append(message.user.getMentionString())
    message.reply(reply.toString())
}

val payoff = commandWithId("!pay", "Mark a completed bet as paid off") { message, id ->
    if (payWager(id) == Result.Success) {
        message.reply("Bet $id is paid off.")
    } else {
        message.reply("Failed to mark bet $id as paid off.")
    }
}

// Matt's graph algorithms

private fun zeroSumSubsets(balances: IntArray): List<IntArray> {
    val smallestSubset = smallestSubsetSum(balances)
    if (smallestSubset.size == balances.size) {
        return listOf(smallestSubset)
    }
    
}

private fun smallestSubsetSum(balances: IntArray): IntArray {
    if (balances.isEmpty() || balances.size == 1) {
        return balances
    }
    for (subsetSize in 2..balances.size + 1) {
        for (subset in subsets(balances.indices.toList(), subsetSize)) {
            if (subset.map { i -> balances[i] }.sum() == 0) {
                return subset.toIntArray()
            }
        }
    }
    throw IllegalStateException("balances don't sum to 0")
}

private fun subsets(remaining: List<Int>, subsetSize: Int) = sequence {
    if (subsetSize == 0) {
        listOf<Int>()
    } else if (subsetSize == remaining.size) {
        yield(remaining)
    } else {
        for (i in remaining.indices) {
            yieldAll(subsets(remaining.filterIndexed { _, idx -> idx != i }, subsetSize))
        }
    }
}

// End graph algorithms

private fun commandWithId(name: String, help: String, body: (Valid, Int) -> Unit): Command =
    Command(name, help) { message ->
        val idString = message.contents.removePrefix(name).trim()
        val id = try {
            idString.toInt()
        } catch (e: NumberFormatException) {
            message.reply("Invalid Syntax. Try: $name ID")
            return@Command
        }
        body(message, id)
    }
