# Phase 11: conversation with Master AI

The conversation stands at the top of Master AI → Command Center. The owner writes or speaks a question in
English or Kurdish (Sorani). FOT answers from its own calculations and stored results. A model of the owner
can explain the same evidence.

## What a question does

`ChatRouter` decides with fixed rules, without a model and without a network.

| Question or instruction | Work |
|---|---|
| Trend, support and resistance, sweeps, volatility, data | `QxSnapshotStudy` reads the visible bars of the chart, also in a replay |
| "Should I buy?" | the same reading, and the sentence that FOT gives no advice to trade |
| Delta, big trades, order book | says that candles do not show this |
| A market that the chart does not show | offers to open that chart; no answer from the wrong bars |
| "What is known about …", "why do …" | the local search over packs and own results |
| "Research one year of Gold M5 …" | starts a research mission |
| A research text without a market, or with another possible meaning | asks first |
| Status, pause, continue, cancel | controls the mission; cancel asks first |

Every answer names its bars and has numbered evidence lines (E1, E2, …). Demo prices carry a warning. When
the bars fail the quality check, there is no answer. The last 200 messages are saved in
`master_ai_chat.json` and are there after a restart. A mission card in the conversation shows the state of now.

## The AI model

- The model gets the question, the source line and the evidence lines that may leave the phone. Text of an
  imported pack and notes of own research stay on the phone and are marked so.
- It uses the direct connection that proposals use: one request for one consent, a reservation before the
  request, endpoints without data retention only, and no retry.
- Without a standing consent the owner sees the model, the provider, the highest price and the exact text
  before the request. The standing consent in Settings holds for one model and one limit. A change ends it.
- The answer must be JSON with `answer`, `cites` and `missing`. An answer that cites evidence which was not
  sent, or that promises a result, is not shown. Numbers that are not in the evidence are named in a warning.
  The sign of a number and the meaning of a sentence are not checked.

## Voice

- Input: the speech app of the phone (`ACTION_RECOGNIZE_SPEECH`). It holds the microphone, so FOT still asks
  for no permission except the network. The text goes into the input field and is not sent by itself.
- Output: the speech service of the phone reads an answer aloud, on a tap or always.
- That app and that service decide which languages they know. If Kurdish is missing, FOT says so.

## Settings

"Master AI" in the Settings panel: model, limit of all AI costs, standing consent, budget of a research that
starts in the conversation, speech language and reading aloud. The research panels take the model from there.

## Repaired with it

- "Analyze visible chart" treated live candles of the exchange and imported datasets as an unverified feed,
  so it never gave a result for them. They now have their own source kinds. An unknown feed is still refused.
- The status list in Settings always said that no live data and no AI provider exist. It now shows the choice
  of the owner.

## Tests

- `ChatRouterTest`, `ChatAnswersTest`, `ChatPromptTest`, `ConversationStoreTest`, `QxDirectSessionTest`.
- `MasterAiChatTest`: question, evidence and restart; another market; consent and price; research from the
  conversation; speech input; settings.

## Limits

- No real model and no real speech app was used. The tests use a stand-in for both.
- The rules know common words only. An unknown sentence becomes a search in the knowledge.
- The texts of missions, warnings of the engines and knowledge entries are in English.
- The buttons and labels of the app are in English.
