package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import com.fot.core.autonomous.execution.AccountTerms
import com.fot.core.designsystem.components.FotBulletList
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotDisclosure
import com.fot.core.designsystem.components.FotDropdown
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.omega.account.AccountFacts
import com.fot.core.p23.omega.account.AccountQuestion
import com.fot.core.p23.omega.account.QuoteCheck
import com.fot.core.p23.qx.QxRunReplay
import java.math.BigDecimal
import java.util.Locale

private val NUMBER = KeyboardOptions(keyboardType = KeyboardType.Decimal)
private fun text(v: Double) = BigDecimal(v.toString()).stripTrailingZeros().toPlainString()

/** The shown rule with an account of the owner: its size, its deposit, the smallest order, another currency and the trading hours. */
@Composable
internal fun RunAccountSection(controller: AutonomousController, run: QxRunReplay) {
    val data = remember(run) { controller.datasetCatalog?.get(run.datasetId) } ?: return
    FotDisclosure("With your account", testTag = "account_open") { AccountForm(controller, run, data) }
}

/** The trades of the shown rule at the bid and ask that are saved for its days. */
@Composable
internal fun RunQuotesSection(controller: AutonomousController) {
    val t = FotTheme.tokens
    val replays = controller.replays
    FotDisclosure("At the real bid and ask", testTag = "quotes_open") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            FotText("The test assumes a spread. With saved tick files the same orders can be filled at the bid and ask of their moment.", style = t.type.caption, color = t.colors.textSecondary)
            FotButton("Fill at saved quotes", onClick = replays::askQuotes, enabled = !replays.quotes.working && !replays.account.working, loading = replays.quotes.working,
                size = FotButtonSize.SMALL, testTag = "quotes_run")
            replays.quotes.problem?.let { FotNotice(it, testTag = "quotes_problem") }
            replays.quotes.answer?.let { Column(Modifier.testTag("quotes_answer")) { FotBulletList(QuoteCheck.lines(it)) } }
        }
    }
}

@Composable
private fun AccountForm(controller: AutonomousController, run: QxRunReplay, data: DatasetManifest) {
    val t = FotTheme.tokens
    val replays = controller.replays
    // What the exchange said about its amounts, when the owner follows this market.
    val market = remember(run) { controller.terminal.liveSettings.instruments.firstOrNull { it.symbol == run.instrument && !it.demoOnly } }
    val quote = remember(run) { market?.quoteCurrency?.takeIf { it.isNotEmpty() } ?: AccountFacts.quoteCurrency(run.instrument) ?: "" }
    val hours = remember(run) { AccountFacts.hours(data) }
    var capital by rememberSaveable(run.planId) { mutableStateOf("1000") }
    var prices by rememberSaveable(run.planId) { mutableStateOf(quote) }
    var currency by rememberSaveable(run.planId) { mutableStateOf(quote) }
    var risk by rememberSaveable(run.planId) { mutableStateOf("0.5") }
    var deposit by rememberSaveable(run.planId) { mutableStateOf("100") }
    var units by rememberSaveable(run.planId) { mutableStateOf("1") }
    var step by rememberSaveable(run.planId) { mutableStateOf(market?.lot?.step?.let(::text).orEmpty()) }
    var least by rememberSaveable(run.planId) { mutableStateOf(market?.lot?.min?.let(::text).orEmpty()) }
    var short by rememberSaveable(run.planId) { mutableStateOf(AccountFacts.canShort(data)) }
    var flat by rememberSaveable(run.planId) { mutableStateOf(false) }
    var rate by rememberSaveable(run.planId) { mutableIntStateOf(0) }
    val from = prices.trim().uppercase(Locale.ROOT)
    val to = currency.trim().uppercase(Locale.ROOT)
    val rates = remember(run, from, to) { if (from.isEmpty() || to.isEmpty() || from == to) emptyList() else controller.datasetCatalog?.let { AccountFacts.rateDatasets(it, from, to) }.orEmpty() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
        FotText("The tests count in multiples of the risk, so the size of an account does not matter there. This trades the same test windows with an account as you describe it. It changes no result.", style = t.type.caption, color = t.colors.textSecondary)
        FotTextField(capital, { capital = it }, "Capital", keyboardOptions = NUMBER, testTag = "account_capital")
        FotTextField(currency, { currency = it }, "Currency of the account", testTag = "account_currency")
        FotTextField(prices, { prices = it }, "Currency of the prices", testTag = "account_prices")
        if (from.isNotEmpty() && to.isNotEmpty() && from != to) {
            if (rates.isEmpty()) FotNotice("No dataset has the exchange rate between $from and $to. Import one, for example $to$from or $from$to.", testTag = "account_no_rate")
            else FotDropdown("Exchange rate from", rates[rate.coerceIn(rates.indices)].let { "${it.instrument} ${it.resolution.label}" }, rates.map { "${it.instrument} ${it.resolution.label}" }, { rate = it }, testTag = "account_rate")
        }
        FotTextField(risk, { risk = it }, "Risk of one trade in %", keyboardOptions = NUMBER, testTag = "account_risk")
        FotTextField(deposit, { deposit = it }, "Deposit in % of the position", keyboardOptions = NUMBER, supportingText = "100 is an account without borrowed money. 5 is a leverage of 20.", testTag = "account_deposit")
        FotTextField(units, { units = it }, "Units in one lot", keyboardOptions = NUMBER, supportingText = "1 for most coins. Your broker states it for each contract.", testTag = "account_units")
        FotTextField(least, { least = it }, "Smallest order in lots", keyboardOptions = NUMBER, supportingText = "Empty when any amount is possible.", testTag = "account_least")
        FotTextField(step, { step = it }, "Step between orders in lots", keyboardOptions = NUMBER, supportingText = "Empty when any amount is possible.", testTag = "account_step")
        QuantActionRow {
            FotFilterChip("Short trades allowed", short, { short = !short }, testTag = "account_short")
            if (hours != null) FotFilterChip("Close before the market closes", flat, { flat = !flat }, testTag = "account_flat")
        }
        val question = remember(capital, currency, prices, risk, deposit, units, least, step, short, flat) {
            runCatching {
                fun number(name: String, s: String) = s.trim().replace(',', '.').toDoubleOrNull() ?: throw IllegalArgumentException("$name is not a number.")
                AccountQuestion(number("The capital", capital), number("The risk", risk), AccountTerms(to, from, number("The size of a lot", units),
                    step.trim().ifEmpty { null }?.let { number("The step", it) }, least.trim().ifEmpty { null }?.let { number("The smallest order", it) },
                    marginPct = number("The deposit", deposit), canShort = short, flatBeforeClose = flat && hours != null))
            }
        }
        question.exceptionOrNull()?.let { FotNotice(it.message ?: "Something in the form is not right.", testTag = "account_wrong") }
        FotButton("Calculate", onClick = { question.getOrNull()?.let { replays.askAccount(it, rates.getOrNull(rate.coerceAtMost(rates.lastIndex))?.datasetId) } },
            enabled = question.isSuccess && !replays.account.working && !replays.quotes.working, loading = replays.account.working, size = FotButtonSize.SMALL, testTag = "account_run")
        replays.account.problem?.let { FotNotice(it, testTag = "account_problem") }
        replays.account.answer?.let { Column(Modifier.testTag("account_answer")) { FotBulletList(it.lines()) } }
    }
}
