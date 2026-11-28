# Wispr Flow vs CrispType Benchmark & Gap Analysis

> **Source:** Real-world side-by-side dictation capture from a live webinar session (November 28, 2026).
> **Purpose:** Document exact failure modes, acoustic/ASR misrecognitions, Layer 2 formatting gaps, repetition handling, and paragraph spacing differences between Wispr Flow and CrispType so we can systematically tune Parakeet + Qwen2.5.

---

## 1. Raw Comparison

### Wispr Flow Output:
```text
Or write like Web of Scenty and you should be able to write exactly like me using the info in the above document. Try to build this.

Going through all my LinkedIn content, talking about how I write my LinkedIn content, I gave the document to AI and I asked it to convert it into a skill. That's it. The moment I asked AI to convert it into a skill, guess what? AI worked for the next 20 minutes and created something called a skill. It taught itself how to write like me.

You know what I have to do? I have to click on the save button, saying, "Please remember this." That's it. Now AI knows how to write LinkedIn content exactly like me and all I have to say is, "What was the topic?" The topic was, "Okay this was the prompt, right?" I give exactly the same prompt, okay? I give exactly the same prompt right now and I just say, "Make the LinkedIn post exactly in my own style, using the skill." That's it. That is it, guys.

Now that AI has learned how to write like me and I saved the skill, at any point in time, forever, I could open any Claude window. I can just say, "Write a LinkedIn post on this topic and write it exactly like me, using the skill." You know what? AI will do the research itself. AI will remind itself how I write my LinkedIn content and will try to replicate the style of my writing.

Guys, look at this. It used the skill, "write like Vaibhav," and wrote the whole LinkedIn post. In fact let's do something fun, okay? I'm going to put both of them next to each other. Just read both. The one on the right is written in my own style. The one on the left is written by AI. Both of them are powered by Claude but look at the difference.

92 million jobs will disappear by 2030 but here's the thing: 170 million new jobs will be created in the same time. No this is not my numbers. The real question is, which side of these numbers will you be on? Let me explain. Superintelligence is not a sci-fi movie anymore. Every few months models get smarter. Blah blah blah, writing, research, and all of that, and that is why I call 
```

### CrispType Output:
```text
Of CSNT, and you should be able to write exactly me using the info in the above document. Try to build Going through all my LinkedIn content, talking about how I write my LinkedIn content. I gave that document to AI and asked it to convert it into a skill. The moment I asked AI to convert it into a skill, guess what? AI worked for the next 20 minutes and created something called a skill. It taught itself how to write me. And what I have to do? I have to click on the save button. That's it. I have to click on the save button saying, "please remember this." And what? Now AI knows how to write a LinkedIn content exactly me. And all I have to do is say, what was the topic? The topic was Okay, this was a prompt, right? I give exactly the same prompt. Okay, this was a prompt, right? I give exactly the same prompt. And I just said to make the LinkedIn post. Exactly in my own style. Using the skill. That's it. That is it guys. Now that AI has learned how to write me and I've saved the skill at any point of time forever, I could open any cloud window and say, "write a LinkedIn post on this topic," and it can write it exactly me. Using the skill, AI will do the research itself. AI will remind itself how I write my LinkedIn content and will try to replicate the style of my writing. Guys, look at this. It used the skill right WebHub and wrote the whole LinkedIn post. In fact, let's do something fun. Okay. I’m gonna put both the I'm going to put both of them next to each other. Just read both - the one on the right is written in my own style. The one on the left is written by AR. Both are powered by Claw, but look at the difference: 92 million jobs will disappear by 2030. But here's the thing - 170 million new jobs will be created in the same time. No, this is not my numbers. The real question is, which side of these numbers will you be on? Let me explain. Super intelligence is not a sci-fi movie anymore. Every few months, models get smarter. Writing research and all of that, blah, blah, blah. That is why I call 
```

---

## 2. Key Differences & Gap Breakdown

### Gap 1: Paragraph Breaks & Line Spacing (Readability)
- **Wispr Flow:** Breaks long continuous dictation into **5 distinct thematic paragraphs** (separated by `\n\n`), making the speech read like an article/LinkedIn post.
- **CrispType:** Emitted **one giant unbroken wall of text**.
- **Root Cause:**
  - CrispType streams clause-by-clause or delivers single joined segments without instructing the Layer 2 LLM to place structured paragraph breaks on topic shifts or narrative transitions during long sessions.
  - Fix: Enable paragraph segmentation rules in `refiner.py` when total output exceeds ~60 words.

### Gap 2: Indian English / Name & Tech Acoustic Recognition (Layer 1 ASR & Vocabulary)
| Spoken Audio | Wispr Flow Result | CrispType Result | Analysis / Why it failed |
| :--- | :--- | :--- | :--- |
| **"Vaibhav"** (Indian speaker name) | `"write like Vaibhav"` | `"right WebHub"` | Parakeet ASR heard phonetic Indian name "Vaibhav" and decoded "WebHub" because Indian name phonotactics aren't in the base vocabulary. Wispr Flow either has Indian name biasing or context awareness. |
| **"Claude"** (Anthropic AI) | `Claude` | `cloud` / `Claw` | Tech vocabulary gap. "Claude" acoustic matches "cloud" or "claw" without custom dictionary or tech model biasing. |
| **"AI"** | `AI` | `AR` (in one spot: *"written by AR"*) | Acoustic misclassification ("AI" vs "AR") in noisy speech. |
| **"Superintelligence"** | `Superintelligence` (single word) | `Super intelligence` (split) | Compound tech noun segmentation. |
| **"write like me"** | `write like me` | `write me` | Word dropout / clipped "like" preposition in fast speech. |

### Gap 3: Stutter & Self-Correction Deduplication
- **Spoken audio:** Speaker repeated himself: *"Okay, this was a prompt, right? I give exactly the same prompt. Okay, this was a prompt, right? I give exactly the same prompt."*
- **Wispr Flow:** Deduplicated the false start / repetition cleanly down to:
  > *"The topic was, 'Okay this was the prompt, right?' I give exactly the same prompt, okay? I give exactly the same prompt right now..."*
- **CrispType:** Output the full duplicate loop verbatim:
  > *"Okay, this was a prompt, right? I give exactly the same prompt. Okay, this was a prompt, right? I give exactly the same prompt."*
- **Another instance:**
  - CrispType: *"I’m gonna put both the I'm going to put both of them next to each other."* (False start "I'm gonna put both the" wasn't stripped).
  - Wispr Flow: *"I'm going to put both of them next to each other."* (Completely cleaned!).
- **Root Cause:**
  - The Layer 2 LLM prompt needs more aggressive multi-clause and intra-clause repetition/false-start pruning.

### Gap 4: Punctuation, Quoting, and Sentence Cadence
- **Direct Quotes:**
  - Wispr: `saying, "Please remember this."` (Proper capitalized quote).
  - CrispType: `saying, "please remember this."` (Lowercase inside quotes).
- **Dialogue & Questions:**
  - Wispr: `You know what I have to do? I have to click on the save button...`
  - CrispType: `And what I have to do? I have to click on the save button. That's it. I have to click on the save button saying...`
- **Lists / Numerals:**
  - Wispr: `here's the thing: 170 million new jobs...`
  - CrispType: `here's the thing - 170 million new jobs...`

---

## 3. Action Items for Next Backend/Model Polish Pass

1. **Paragraphing Engine (Layer 2 `refiner.py`):**
   - Inject paragraph break heuristics (`\n\n`) on narrative shifts, rhetorical questions, and dialogue boundaries when transcripts exceed 50+ words.
2. **False Start & Repeated Phrase Filter:**
   - Strengthen multi-word n-gram deduplication and false start truncation (e.g. `"I'm gonna put both the I'm going to..."` -> `"I'm going to..."`).
3. **Tech / AI / Indian Domain Dictionary Expansion:**
   - Add default seeded domain entries to `SettingsStore` / server dictionary: `Claude`, `Anthropic`, `Vaibhav`, `AI`, `Superintelligence`, `Cursor`, `ChatGPT`.
4. **Quotation Capitalization Guard:**
   - Ensure quoted speech begins with standard uppercase (`"Please remember this"` instead of `"please remember this"`).
