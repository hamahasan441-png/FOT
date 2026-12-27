# The AI providers of Master AI

One provider and one exact model work at a time. The owner chooses them in Settings, with a key of their own. FOT never changes to another
model or provider by itself, and it refuses an answer that names another model than the chosen one.

| Provider | Request | Tools | While an answer comes | Price |
|---|---|---|---|---|
| OpenRouter | Chat completions, only endpoints that are listed as keeping no data | Forced call when the model has it, else JSON | No progress: the stream does not say which provider answers, and FOT checks that | From its public list |
| Anthropic | Messages API, version 2026-10-21 | Asked for in the instructions, because current models refuse a forced call | Name of the tool and characters written | The owner enters it |
| OpenAI | Responses API, `store: false` | A call is required | The same | The owner enters it |
| Gemini | `streamGenerateContent`, `store: false` | A call is required | The same | The owner enters it |
| This phone | None: a model file works on the phone itself | Written as text in the form of the model | Characters written | None |

The formats come from the documentation of Anthropic, the Python library of OpenAI 3.76.1, the discovery file of Google (revision 20261223)
with its library 3.12.0, and the Python library of OpenRouter 1.3.355.

## Rules that hold for every provider on the internet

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

## The model on the phone

The owner imports a model file after the app is installed. It is not in the repository or in the app, and FOT does not download it.

- **The file FOT was built for** is `LFM3-1.7B_mixed_int4_ekv4096.litertlm` of `huggingface.co/litert-community/LFM3-1.7B-LiteRT`: 1,441,693,696 bytes, SHA-256
  `662dd1c3d844081ccfaaac8ee26daf477788f08aedbc7588d52465296064de64`, LFM Open License v1.0. Another `.litertlm` file is taken too, and the page says that FOT does
  not know it. A file with room for fewer than 4,096 tokens is refused.
- **Import:** Settings, AI model, "This phone". The file is copied into the private storage of the app, where no backup takes it, and checked while it is copied: its
  first bytes, its length and its SHA-256. An import that fails or is stopped leaves the earlier model as it was. One model is kept at a time.
- **What runs it:** LiteRT-LM of Google, version 0.19.1, in a process of its own (`:phonemodel`). When Android ends that process or the library crashes, FOT and its
  paper desk go on. The process ends its work 90 seconds after the last answer and gives the memory back.
- **One engine for each question.** LFM3 keeps a running state, and in this version of the library a second conversation starts from what the first one left
  (LiteRT-LM issue 3165). During a task the next engine is made while the tools run.
- **Graphics chip first.** When it fails and the processor can do the same question, FOT remembers the reason and stays on the processor until the owner lets the
  graphics chip try again. A process that dies gets one more try first, because Android may only have needed its memory.
- **A smaller request.** The model reads and writes 4,096 tokens together, so `PromptRoom` gives it shorter rules, five tools chosen by the words of the goal, a search for the
  others, and facts and results cut to what fits. FOT counts tokens by an estimate that is meant to be too high. When the library still says "too long", the next request is a quarter smaller.
- **The same checks.** Each call is checked against the kind of its fields, each answer against its evidence, and a second request checks the answer again. The exam is the same.
- **What it cannot do:** propose strategies for a mission. Such a proposal needs more room than there is.
- **No price and no consent for sending,** because nothing is sent. A task still waits for the owner, because it can change the chart. An answer to every question is a
  choice in Settings, because each one takes time and power.

What was read for this, and what came from it: `google-ai-edge/LiteRT-LM` (the interface and its limits), `google-ai-edge/gallery` (import by the file picker, the note about little
memory) and `google-ai-edge/litert-samples`, sample `offline_planner` (the same model file: an engine for each request, greedy choice, no thinking, tools through the template, the names
of the OpenCL libraries). The code is FOT's own. Recorded as V5-DEC-28.

## What was not checked

No request was sent to a real provider, because no key is here. The tests answer with texts in the documented formats. The first real check is
"Check key and list models" in Settings: it costs nothing and sends no question.

The model on the phone has run on no phone and on no computer here: the file could not be loaded, and the library in the app is for phones only. The tests use a script that answers in the form
that the card of LFM3 describes. So its speed, its memory, its marks in the exam and the count of tokens are open. "Test it" and the exam in the app answer the first three.
