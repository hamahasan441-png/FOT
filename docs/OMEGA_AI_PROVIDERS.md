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
  others, and facts and results cut to what fits. Calls that ran stand there as calls with their results, in the template of the model, and the goal stands once more at the end.
  FOT counts tokens by an estimate that was 1.1 to 1.7 times too high against the tokenizer of LFM3. When the library still says "too long", the next request is a quarter smaller.
- **FOT does what the model does badly.** When the goal names a formula and asks whether it predicts, works or holds, FOT runs `StudyFormula` before the model is asked. A study counts
  as a trial, so a goal that only wants to draw or calculate the formula starts none. The model answers in plain text, without a call. An answer that breaks off is asked for again, shorter.
  A mere warning is sent back once, not twice, because each try takes the owner's time.
- **No thinking.** On a computer an answer with thinking took 65 to 75 seconds instead of 10 to 20, and many came back empty. With a thought of at most 300 tokens the model called tools
  that did not fit. Both trials were stopped before their end.
- **The same checks.** Each call is checked against the kind of its fields, each answer against its evidence, and a second request checks an answer that rests on results. The exam is the same.
  An answer that begins with yes and ends with no, or says yes although it cannot be determined, goes back; this holds for every provider.
- **What it cannot do:** propose strategies for a mission. Such a proposal needs more room than there is.
- **No price and no consent for sending,** because nothing is sent. A task still waits for the owner, because it can change the chart. An answer to every question is a
  choice in Settings, because each one takes time and power.

What was read for this, and what came from it: `google-ai-edge/LiteRT-LM` (the interface and its limits), `google-ai-edge/gallery` (import by the file picker, the note about little
memory) and `google-ai-edge/litert-samples`, sample `offline_planner` (the same model file: an engine for each request, greedy choice, no thinking, tools through the template, the names
of the OpenCL libraries). The code is FOT's own. Recorded as V5-DEC-28.

## What was not checked

No request was sent to a real provider, because no key is here. The tests answer with texts in the documented formats. The first real check is
"Check key and list models" in Settings: it costs nothing and sends no question.

The model has run on no phone yet. So its speed and memory there are open, and its marks can differ, because the graphics chip calculates with less precision. "Test it" and the exam
in the app show them.

## What the model can do, measured on a computer

The file named above ran here on a processor with 4 cores, through the same `LiteRtRunner`, the same requests and the same exam as in the app. Each exam has 12 questions on prices that FOT
makes. It is passed with 10 right and at most 1 wrong.

| Seeds of the exam | State of FOT | Right | Wrong or no answer | Passed |
|---|---|---|---|---|
| 10, 11, 12, never used before | final | 12, 10, 10 of 12 | 0, 2, 2 | 1 of 3 |
| 7, 8, 9, never used before | before a formula that held was worded clearly | 11, 8, 9 of 12 | 1, 4, 3 | 1 of 3 |
| 4 | before FOT ran the study itself and looked for contradictions | 6 of 12 | 6 | no |

- **So this model is an assistant whose answers need a look at their reason.** About one answer in ten was wrong. The exam said "Not passed" two times out of three, and that is right.
- **What it does badly:** it writes the first word before it compared the numbers, so an answer can begin with yes while its reason says no. It says yes although FOT names the subject as unknown.
  FOT finds many of these contradictions, asks once more, and shows a warning when the second answer has the fault too.
- **Time here:** 2 to 3 seconds to load, about 16 seconds for a usual reply and 43 at most, one or two requests for 31 of the 36 questions, about 40 seconds for a question. The longest request with its answer had 2,206 of 4,096 tokens in the last three exams.
- Seeds 1 to 5 were used to tune the requests, so their marks prove nothing and are not in the table, except the start of seed 4.
