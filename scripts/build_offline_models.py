"""
Offline Asset Builder for MindType AI Keyboard
Generates:
  1. app/src/main/assets/language_model.db  (Indexed SQLite unigrams, bigrams, trigrams)
  2. app/src/main/assets/vocab_vectors.bin   (15,000 words x 64 float32 semantic vectors)
  3. app/src/main/assets/emoji_semantic.bin  (800+ emojis x 64 float32 semantic vectors)

Install dependencies:
  pip install sentence-transformers emoji nltk numpy scikit-learn
"""

import os
import re
import sqlite3
import struct
from collections import Counter, defaultdict

import emoji
import nltk
import numpy as np
from sentence_transformers import SentenceTransformer
from sklearn.decomposition import PCA

ASSETS_DIR = os.path.join("app", "src", "main", "assets")
os.makedirs(ASSETS_DIR, exist_ok=True)

EMBED_DIM = 64
MAX_VOCAB = 15000


def collect_corpora():
    for pkg in ("brown", "reuters", "nps_chat", "webtext", "words"):
        try:
            nltk.download(pkg, quiet=True)
        except Exception:
            pass

    sentences = []
    for corpus_mod in (nltk.corpus.brown, nltk.corpus.webtext, nltk.corpus.nps_chat):
        try:
            if hasattr(corpus_mod, "sents"):
                sentences.extend(corpus_mod.sents())
            elif hasattr(corpus_mod, "posts"):
                sentences.extend(corpus_mod.posts())
        except Exception:
            pass

    # Fallback / conversational booster sentences
    conversational_seed = [
        "how are you doing today", "i am on my way home", "thank you so much for your help",
        "good morning have a great day", "good night sleep well", "let me know when you are free",
        "sounds good to me", "i will call you back later", "see you tomorrow morning",
        "happy birthday to you", "congratulations on your new job", "i am so tired right now",
        "what time is the meeting today", "can you send me the details", "i love this so much",
        "that is really funny", "no problem at all", "have a safe flight", "let us grab some coffee",
        "i just finished my exams", "working on a new project", "where are you right now"
    ] * 25
    for s in conversational_seed:
        sentences.append(s.split())

    return sentences


def build_sqlite_language_model(sentences):
    db_path = os.path.join(ASSETS_DIR, "language_model.db")
    if os.path.exists(db_path):
        os.remove(db_path)

    unigrams = Counter()
    bigrams = Counter()
    trigrams = Counter()

    word_re = re.compile(r"^[a-z']{1,24}$")

    for sent in sentences:
        clean = [w.lower().strip(".,!?;:\"()[]") for w in sent]
        clean = [w for w in clean if word_re.match(w)]
        for i, w in enumerate(clean):
            unigrams[w] += 1
            if i >= 1:
                bigrams[(clean[i - 1], w)] += 1
            if i >= 2:
                trigrams[(clean[i - 2], clean[i - 1], w)] += 1

    # Ensure broad English dictionary coverage from NLTK words
    try:
        for w in nltk.corpus.words.words():
            wl = w.lower()
            if word_re.match(wl) and wl not in unigrams:
                unigrams[wl] = 1
    except Exception:
        pass

    conn = sqlite3.connect(db_path)
    cur = conn.cursor()
    cur.executescript("""
        PRAGMA journal_mode = OFF;
        PRAGMA synchronous = OFF;
        CREATE TABLE unigrams (
            word TEXT PRIMARY KEY,
            len INTEGER NOT NULL,
            freq REAL NOT NULL
        );
        CREATE INDEX idx_unigrams_len ON unigrams(len);

        CREATE TABLE bigrams (
            w1 TEXT NOT NULL,
            w2 TEXT NOT NULL,
            freq REAL NOT NULL,
            PRIMARY KEY (w1, w2)
        );
        CREATE INDEX idx_bigrams_w1 ON bigrams(w1, freq DESC);

        CREATE TABLE trigrams (
            w1 TEXT NOT NULL,
            w2 TEXT NOT NULL,
            w3 TEXT NOT NULL,
            freq REAL NOT NULL,
            PRIMARY KEY (w1, w2, w3)
        );
        CREATE INDEX idx_trigrams_w1_w2 ON trigrams(w1, w2, freq DESC);
    """)

    top_unigrams = unigrams.most_common(60000)
    cur.executemany(
        "INSERT INTO unigrams(word, len, freq) VALUES (?, ?, ?)",
        [(w, len(w), float(f)) for w, f in top_unigrams]
    )

    top_bigrams = [(w1, w2, float(f)) for (w1, w2), f in bigrams.items() if f >= 2]
    top_bigrams.sort(key=lambda x: x[2], reverse=True)
    cur.executemany(
        "INSERT OR IGNORE INTO bigrams(w1, w2, freq) VALUES (?, ?, ?)",
        top_bigrams[:80000]
    )

    top_trigrams = [(w1, w2, w3, float(f)) for (w1, w2, w3), f in trigrams.items() if f >= 2]
    top_trigrams.sort(key=lambda x: x[3], reverse=True)
    cur.executemany(
        "INSERT OR IGNORE INTO trigrams(w1, w2, w3, freq) VALUES (?, ?, ?, ?)",
        top_trigrams[:80000]
    )

    conn.commit()
    conn.close()
    print(f"Saved {db_path} ({len(top_unigrams)} unigrams, {len(top_bigrams[:80000])} bigrams, {len(top_trigrams[:80000])} trigrams)")
    return [w for w, _ in top_unigrams[:MAX_VOCAB]]


def build_semantic_vectors(vocab_words):
    print("Encoding semantic embeddings with all-MiniLM-L6-v2...")
    model = SentenceTransformer("all-MiniLM-L6-v2")

    # Gather emojis + their official CLDR descriptions
    emoji_entries = []
    for ch, meta in emoji.EMOJI_DATA.items():
        if meta.get("status") != emoji.STATUS["fully_qualified"]:
            continue
        # Skip skin-tone / ZWJ regional bloat to keep ~900 crisp base emojis
        if len(ch) > 2:
            continue
        desc = meta.get("en", "").strip(":").replace("_", " ").replace("-", " ")
        if desc:
            emoji_entries.append((ch, desc))

    emoji_entries = emoji_entries[:950]
    emoji_texts = [f"{desc}" for _, desc in emoji_entries]

    word_vecs = model.encode(vocab_words, batch_size=256, show_progress_bar=False, normalize_embeddings=True)
    emoji_vecs = model.encode(emoji_texts, batch_size=256, show_progress_bar=False, normalize_embeddings=True)

    # Project 384-D -> 64-D via PCA and L2-normalize so dot product == cosine similarity
    combined = np.vstack([word_vecs, emoji_vecs])
    pca = PCA(n_components=EMBED_DIM, random_state=42)
    reduced = pca.fit_transform(combined).astype(np.float32)
    norms = np.linalg.norm(reduced, axis=1, keepdims=True) + 1e-8
    reduced = reduced / norms

    w_red = reduced[:len(vocab_words)]
    e_red = reduced[len(vocab_words):]

    # Write vocab_vectors.bin: [int32 count][int32 dim] + repeated ([uint8 len][utf8 bytes][64 float32])
    vocab_bin_path = os.path.join(ASSETS_DIR, "vocab_vectors.bin")
    with open(vocab_bin_path, "wb") as f:
        f.write(struct.pack("<II", len(vocab_words), EMBED_DIM))
        for word, vec in zip(vocab_words, w_red):
            wb = word.encode("utf-8")
            f.write(struct.pack("<B", len(wb)))
            f.write(wb)
            f.write(vec.tobytes())

    # Write emoji_semantic.bin: [int32 count][int32 dim] + repeated ([uint8 len][utf8 bytes][64 float32])
    emoji_bin_path = os.path.join(ASSETS_DIR, "emoji_semantic.bin")
    with open(emoji_bin_path, "wb") as f:
        f.write(struct.pack("<II", len(emoji_entries), EMBED_DIM))
        for (ch, _), vec in zip(emoji_entries, e_red):
            eb = ch.encode("utf-8")
            f.write(struct.pack("<B", len(eb)))
            f.write(eb)
            f.write(vec.tobytes())

    print(f"Saved {vocab_bin_path} & {emoji_bin_path} ({len(emoji_entries)} semantic emojis)")


if __name__ == "__main__":
    sents = collect_corpora()
    top_words = build_sqlite_language_model(sents)
    build_semantic_vectors(top_words)