# The AI providers of Master AI

One provider and one exact model work at a time. The owner chooses them in Settings, with a key of their own. FOT never changes to another
model or provider by itself, and it refuses an answer that names another model than the chosen one.

| Provider | Request | Tools | While an answer comes | Price |
|---|---|---|---|---|
| OpenRouter | Chat completions, only endpoints that are listed as keeping no data | Forced call when the model has it, else JSON | No progress: the stream does not say which provider answers, and FOT checks that | From its public list |
| Anthropic | Messages API, version 2026-10-21 | Asked for in the instructions, because current models refuse a forced call | Name of the tool and characters written | The owner enters it |
| OpenAI | Responses API, `store: false` | A call is required | The same | The owner enters it |
| Gemini | `streamGenerateContent`, `store: false` | A call is required | The same | The owner enters it |

The formats come from the documentation of Anthropic, the Python library of OpenAI 3.76.1, the discovery file of Google (revision 20261223)
with its library 3.12.0, and the Python library of OpenRouter 1.3.355.

## Rules that hold for every provider

- **The key** is encrypted with a key of the Android Keystore. Each provider has its own file, and none is in a backup. A key goes only to the
  host of its provider, in a header. It is wiped from memory after a request and appears in no message.
- **The limit** counts for all requests of the phone together. The highest possible cost is written down before a request leaves, and it stays
  reserved when the answer is lost. Without a price or without room in the limit nothing is sent.
- **The question** has at most 32,000 bytes. An answer has at most 8,192 tokens and 4 MiB.
- **An answer counts only when it is whole.** A stream that ends early, a call with damaged arguments, a refusal and a cut answer are not used.
- **When the provider is busy**, a task waits as long as the provider asks. After more than a minute it pauses instead.
- **Another model, limit or price** ends the consent of the owner to answer without asking.
- The tokens that the provider counted, and what they cost by the price of the owner, stand next to each request of a task.

## Why without the libraries of the vendors

The app talks to four formats through one small part (`AiWire`, `AiHttp`). The fixed list of hosts, the refusal of redirects, the reservation
before each request and the wiping of the key stand there once. Four libraries would each bring a connection of their own, repeat requests by
themselves and make the app larger. Recorded as V5-DEC-22.

## What was not checked

No request was sent to a real provider, because no key is here. The tests answer with texts in the documented formats. The first real check is
"Check key and list models" in Settings: it costs nothing and sends no question.
