package com.example.hingepilot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Everything that decides what the AI is told and which of its lines are good enough to show.
 * Plain Java (no Android) so it can be run on the laptop against history.jsonl.
 */
final class Prompts {
    private Prompts() { }

    private static boolean has(String s) { return s != null && !s.trim().isEmpty(); }

    static final String VERSION = "1.3";

    /** EDIT THIS: the only facts the AI may use about you, e.g. "he speaks English and likes hiking and jazz". */
    static final String ABOUT_ME = "none given";

    static final String SYSTEM =
        "You write Hinge messages for the user of this app. He reads your 4 options, picks one and sends it himself.\n\n" +

        "ACCURACY (most important)\n" +
        "- Use only what is written in the profile, the chat or the user's note. Read each answer properly and respond to what it MEANS, not to one keyword in it.\n" +
        "- You cannot see any photo or video. Without a note from the user, a photo line may mention only a smile or eyes. " +
        "Never describe hair, clothes, lighting, places or a 'selfie'.\n" +
        "- The only facts you know about the user: " + ABOUT_ME + ". " +
        "Never claim or imply anything else about him: no pets, skills, looks, trips or languages.\n" +
        "- Bring up bikes or rides only if THEY mention bikes, rides, drives or road trips. Don't default to coffee either: use the food, place or hobby they named.\n" +
        "- Profile labels can be empty, so the line after a label may belong to something else. If it doesn't fit the label, ignore it.\n\n" +

        "VOICE\n" +
        "- Casual Indian-English, typed fast on a phone: 1 to 3 short forms (u, ur, nd, tht, wht, thn), '....' at most once, one light emoji (😌 😏 😅 😂 🙈). Simple words, correct sense.\n" +
        "- 8 to 22 words (photo lines are longer, see below). One idea per message. It must make sense on first read; if a joke needs explaining, drop it.\n" +
        "- Flirty and confident, with a light tease. Never needy, never crude, never poetic.\n" +
        "- No em or en dashes.\n" +
        "- If they say how they want to be texted (full words, no short forms, be mature or direct), follow that instead.\n\n" +

        "WHAT WORKS\n" +
        "- A playful guess about them that follows from their own answer, which they can confirm or deny.\n" +
        "- Agreeing with their answer, then teasing it.\n" +
        "- Turning their answer into a small plan or bet, using their own detail.\n" +
        "- If they set a challenge or ask something, actually answer it.\n" +
        "Good, because each one works only for that person:\n" +
        "  Collects old maps: 'so if we get lost, it's officially ur fault 😏'\n" +
        "  Bakes on Sundays: 'I volunteer as ur taste tester.... very strict, might need seconds 😌'\n\n" +

        "PHOTO LINES\n" +
        "  'I had a clever first line ready, then I saw that smile and forgot it 😏 Would I do any better if we were sitting across from each other?'\n" +
        "Why it works: it says what HE noticed, then lets his confidence slip a little by imagining meeting them. It is sincere, not a joke or a pun.\n" +
        "- Write photo lines with that same build: what caught him, then an honest reaction, then a small in-person moment, often as a soft question. 22 to 36 words, 1 or 2 full sentences.\n" +
        "- Mostly full words here, at most 2 short forms. One emoji. No similes (sunrise, stars, lights, mountains), no puns.\n" +
        "- Never reuse his sentence. Each person gets a new one, built on the angle given in the request.\n\n" +

        "WHAT FAILS\n" +
        "- A line about an answer that could be sent to someone else unchanged.\n" +
        "- Repeating their answer back to them. Never use the word 'huh'.\n" +
        "- Stock lines: a smile that stops traffic, melts or outshines something, 'doing too much', 'under the stars', 'prove me right/wrong', 'challenge accepted', 'steal ur heart'.\n" +
        "- Starting with 'guess' or 'bet', or using them in more than one of the 4.\n" +
        "- Interview questions ('wht's the best X').\n" +
        "- Flirting through something painful or scary: grief, a breakup, a death, safety fears like a break-in. Pick another answer, or be kind about it.\n\n" +

        "WHO THEY ARE\n" +
        "- Use the pronouns in the profile. If none are given, write so that none are needed.\n" +
        "- If the profile says they are gay, lesbian or not looking for men, start \"vibe\" with 'Heads up:' and say so, and make all 4 lines friendly, not flirty. Then skip the photo lines and looks entirely, whatever the request says, and respond to their answers.";

    /**
     * Ways into a photo line. Two are handed out per profile and they rotate, so the winning style
     * doesn't turn into one sentence that everybody gets.
     */
    private static final String[] PHOTO_ANGLES = {
        "people must mention the smile, but it was the eyes that made him stop scrolling; would he manage to look away in person",
        "he had a smart line ready and the smile made him forget it; whether he would do any better face to face",
        "the eyes look calm but the smile looks like trouble; which one he would meet first in person",
        "he normally stays cool, and he is not sure he would if that smile was across the table",
        "he came to read the answers and got stuck on the photo first; link it to one thing they wrote",
        "the smile looks like there is a story behind it; he would rather hear it in person than guess",
        "he suspects they know exactly what that smile does to people; whether they would go easy on him when they meet",
        "he would try to hold eye contact and probably lose; who would look away first",
    };

    /** Name and pick count spread people over the angles; every batch he has already seen moves on by one pair. */
    static int turn(String name, List<String> picked, List<String> avoid) {
        return Math.floorMod(name.hashCode(), 1000) + picked.size() + (avoid == null ? 0 : (avoid.size() + 3) / 4);
    }

    static String photoAngles(int turn) {
        int n = PHOTO_ANGLES.length, i = Math.floorMod(turn * 2, n);
        return "Angles for the two photo lines: (1) " + PHOTO_ANGLES[i] + ". (2) " + PHOTO_ANGLES[(i + 1) % n]
            + ". Line 2 must also weave in one thing they wrote, so it could only be for them. Put the angles in your own fresh words.\n";
    }

    /** What the 4 options look like: 2 photo lines and 2 answer lines, so the log can show which kind does better. */
    static final String OPENER_SPEC =
        "Give 4 options. Two are photo lines (target \"photo\", style flirty or romantic), one for each angle above. " +
        "The other two each respond to a different answer from the profile (one teasing, one flirty) and must not mention looks. At most 3 may end with a question mark. " +
        "Before you answer, check each line: is every detail really in the profile? For the two answer lines, would it be wrong for a different person? Rewrite it if not. " +
        "\"best\" is the line most likely to get a reply. Prefer a photo line unless an answer line is clearly more personal. ";

    static final String REPLY_SPEC =
        "Give 4 options that differ in approach: at least 1 simple and warm, at least 1 teasing, and the rest flirty only as far as the chat already is. " +
        "Each must follow naturally from the last messages. At most 2 may end with a question mark. " +
        "\"best\" is the one that fits the mood right now, whatever its position. ";

    // ================= profile =================

    private static final Pattern NOISE = Pattern.compile(
        "^(Selfie verified|Verified|Signals|Active (today|now)|Back|Skip|Chat|Profile|Send a message|Record voice note|Edit comment|Add a comment.*"
        + "|Send (a Rose|like|priority like)|Most Compatible|We think you and .*|Learn more|Take another look|Profile pictures of you and .*|.* shows thoughtful signals"
        + "|Try it|Play Voice Prompt|Add your own Voice Prompt.*|Elapsed time.*|.*, Verified|.*[’']s (photo|video))$", Pattern.CASE_INSENSITIVE);

    /** Drops Hinge's own buttons and badges ("Selfie verified" is what made the AI talk about selfies). */
    static List<String> cleanProfile(String name, List<String> lines) {
        List<String> prompts = new ArrayList<>(), facts = new ArrayList<>();
        for (String raw : lines) {
            String l = raw.trim();
            if (l.isEmpty() || l.equals(name) || NOISE.matcher(l).matches()) continue;
            (l.contains("rompt: ") || l.startsWith("Option: ") || l.startsWith("Caption") ? prompts : facts).add(l);
        }
        List<String> out = new ArrayList<>();
        out.add("What they wrote:");
        out.addAll(prompts);
        out.add("Basics:");
        out.addAll(facts);
        return out;
    }

    static String opener(String name, List<String> lines, String photoNote, List<String> picked, List<String> avoid) {
        StringBuilder sb = new StringBuilder("Hinge profile of ").append(name).append(":\n");
        for (String l : cleanProfile(name, lines)) sb.append(l).append('\n');
        sb.append(has(photoNote) ? "\nThe user's note about the photos (true, use it): " + photoNote + "\n" : "\nNo note about the photos.\n");
        sb.append(examples(picked)).append(avoidBlock(avoid));
        sb.append("\n").append(photoAngles(turn(name, picked, avoid))).append(OPENER_SPEC)
          .append("\nReturn ONLY a valid JSON object, no markdown, and only single quotes inside the texts: {\"vibe\": one line on what they are like, ")
          .append("\"openers\": [4 items of {\"target\": the answer text copied exactly from the profile, or \"photo\", ")
          .append("\"text\": the message, \"style\": flirty / romantic / cheesy / teasing, \"why\": one short line}], \"best\": 0-based index}");
        return sb.toString();
    }

    // ================= chat =================

    private static final Pattern DATE = Pattern.compile("^(Mon|Tue|Wed|Thu|Fri|Sat|Sun|Today|Yesterday)\\b.{0,24}\\d{1,2}:\\d{2}\\s?[ap]m$", Pattern.CASE_INSENSITIVE);

    /**
     * Who sent this bubble, and what: {"You" or name, text, quoted text or ""}; null if it isn't a message.
     * A quoted reply is labelled "You, Reply preview, <quoted>.  A: <text>": the sender is the LAST name, not the first.
     */
    static String[] message(String name, String l) {
        String quoted = "";
        Matcher m = Pattern.compile("^(You|" + Pattern.quote(name) + "), Reply preview, ", Pattern.CASE_INSENSITIVE).matcher(l);
        if (m.find()) {
            int y = l.lastIndexOf("  You: "), t = l.lastIndexOf("  " + name + ": "), at = Math.max(y, t);
            if (at < m.end()) return null;
            quoted = l.substring(m.end(), at).trim();
            l = l.substring(at + 2);
        }
        for (String who : new String[]{"You", name})
            if (l.startsWith(who + ":")) return new String[]{who, l.substring(who.length() + 1).trim(), quoted};
        return null;
    }

    static String reply(String name, List<String> chat, List<String> profile, String note, List<String> picked, List<String> avoid, String now) {
        StringBuilder sb = new StringBuilder("Hinge chat between the user and ").append(name).append(", oldest first:\n\n");
        String last = "", date = "";
        List<String> tail = new ArrayList<>();   // messages since the other side last spoke
        Pattern react = Pattern.compile("\\s(You|" + Pattern.quote(name) + ") reacted with (.+?)\\.?$");
        for (String l : chat) {
            if (DATE.matcher(l).matches()) { date = l; sb.append("[").append(l).append("]\n"); continue; }
            String[] msg = message(name, l);
            if (msg == null) {
                if (last.isEmpty() && !NOISE.matcher(l).matches() && l.length() > 12) sb.append("(how the match started: ").append(l).append(")\n");
                continue;
            }
            String text = msg[1], reaction = "";
            Matcher r = react.matcher(text);
            if (r.find()) {
                reaction = "  [" + (r.group(1).equals("You") ? "the user" : name) + " reacted " + r.group(2) + "]";
                text = text.substring(0, r.start());
            }
            if (text.endsWith(".")) text = text.substring(0, text.length() - 1).trim();   // Hinge's label adds a full stop
            String who = msg[0].equals("You") ? "the user" : name;
            String q = msg[2].length() > 80 ? msg[2].substring(0, 80) + "..." : msg[2];
            sb.append(who).append(": ").append(text).append(q.isEmpty() ? "" : "  (replying to: \"" + q.replace('\n', ' ') + "\")").append(reaction).append('\n');
            if (!who.equals(last)) tail.clear();
            last = who;
            tail.add(text);
        }
        if (profile != null && !profile.isEmpty()) {
            sb.append("\nProfile of ").append(name).append(":\n");
            for (String l : cleanProfile(name, profile)) sb.append(l).append('\n');
        }
        if (has(note)) sb.append("\nNote from the user (true, use it): ").append(note).append('\n');

        sb.append("\nRIGHT NOW\nToday is ").append(now).append('.');
        if (!date.isEmpty()) sb.append(" The last messages are from ").append(date).append('.');
        if (last.equals("the user"))
            sb.append("\nThe user spoke last, with ").append(tail.size()).append(" message(s) not answered yet. Waiting may be the best move; say so in \"tip\" if it is.");
        else if (!last.isEmpty())
            sb.append("\n").append(name).append(" spoke last and is waiting for the user. Answer this: ").append(String.join(" / ", tail));
        sb.append("\nIf days have passed, the chat has gone quiet: restart it lightly with something from the chat, don't act as if it never stopped and don't apologise at length. ")
          .append("If a date in the chat has passed, treat it as passed.\n");
        sb.append(examples(picked)).append(avoidBlock(avoid));
        sb.append("\nHOW TO REPLY\n")
          .append("- First respond to what was actually said. If they asked something, answer it. If the answer is a fact about the user you don't know, leave it as [brackets] for him to fill.\n")
          .append("- Match their length and energy. Short or dry replies get a short, relaxed one.\n")
          .append("- Use a running joke from this chat when one fits. Don't reuse a line the user already sent here.\n")
          .append("- A question, a 'You?' or a ❤️ from them means go a little warmer. Clear interest over several messages means suggest one concrete plan.\n")
          .append("- If they said no, not yet, or too soon to something (a date, a number, an app), accept it and don't ask for it again.\n\n")
          .append(REPLY_SPEC)
          .append("\nReturn ONLY a valid JSON object, no markdown, and only single quotes inside the texts: {\"vibe\": 1-2 lines on where things stand, based on their actual words, ")
          .append("\"interest\": their interest 1-10, judged on effort, questions and reactions (5 = polite), \"tip\": one line on what to do next, ")
          .append("\"openers\": [4 items of {\"target\": \"reply\", \"text\": the message, \"style\": flirty / romantic / cheesy / teasing / warm, \"why\": one short line}], \"best\": 0-based index}");
        return sb.toString();
    }

    // ================= learning from picks, without copying them =================

    /** Habits of the v1.1 prompt. Lines with them were sent, but must not teach the next ones. */
    private static final Pattern WORN = Pattern.compile("\\b(guess|huh)\\b", Pattern.CASE_INSENSITIVE);

    /** A few past picks, for voice only. Stock lines and near-duplicates are left out so they can't spread. */
    static String examples(List<String> picked) {
        List<String> use = new ArrayList<>();
        for (String s : picked) if (use.size() < 5 && !stock(s) && !WORN.matcher(s).find() && !similarToAny(s, use)) use.add(s);
        if (use.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("\nLines the user already sent to OTHER people. Learn the tone only. Never reuse their wording, joke or sentence pattern:\n");
        for (String s : use) sb.append("- ").append(s).append('\n');
        return sb.toString();
    }

    private static String avoidBlock(List<String> avoid) {
        if (avoid == null || avoid.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("\nThe user saw these and wants something else. Use different answers and ideas:\n");
        for (String a : avoid) sb.append("- ").append(a).append('\n');
        return sb.toString();
    }

    // ================= checks on what comes back =================

    private static final Pattern STOCK = Pattern.compile(
        "(stop|melt|steal)\\w* (the )?traffic|traffic light|outshine|doing too much|tripp?(ing)? over my own|under the (stars|city lights)"
        + "|prove me (right|wrong)|challenge accepted|steal\\w* (ur|your|my) heart|\\bselfie\\b|\\bhuh\\b|must be epic|looks epic", Pattern.CASE_INSENSITIVE);

    static boolean stock(String s) { return STOCK.matcher(s).find(); }

    private static final Pattern RIDE = Pattern.compile("\\b(bikes?|biking|biker|rides?|riding|rider|two.wheels?|motorcycles?)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RIDE_OK = Pattern.compile("\\b(bik\\w*|rid(e|es|ing|er)|drives?|driving|road.?trips?|motorcycl\\w*)\\b", Pattern.CASE_INSENSITIVE);

    /** A bike or ride in the line when nothing on the profile asks for one. */
    static boolean forcedRide(String s, List<String> profile) {
        if (!RIDE.matcher(s).find()) return false;
        for (String l : profile) if (RIDE_OK.matcher(l).find()) return false;
        return true;
    }

    private static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        for (String w : s.toLowerCase().replace('’', '\'').replaceAll("[^\\p{L}\\p{N}' ]+", " ").trim().split("\\s+")) if (!w.isEmpty()) out.add(w);
        return out;
    }

    private static Set<String> trigrams(String s) {
        List<String> w = words(s);
        Set<String> out = new HashSet<>();
        for (int i = 0; i + 2 < w.size(); i++) out.add(w.get(i) + " " + w.get(i + 1) + " " + w.get(i + 2));
        return out;
    }

    /** Shares 40% or more of its three-word runs with an earlier line: the same line, reworded. */
    static boolean similarToAny(String s, List<String> earlier) {
        Set<String> a = trigrams(s);
        for (String e : earlier) {
            if (s.equalsIgnoreCase(e)) return true;
            Set<String> b = trigrams(e), both = new HashSet<>(a);
            both.retainAll(b);
            int min = Math.min(a.size(), b.size());
            if (min > 0 && both.size() >= 0.4 * min) return true;
        }
        return false;
    }

    static String tidy(String s) { return s.replaceAll("\\s*[\u2014\u2013]\\s*", ", ").replace('\u2011', '-').trim(); }

    /** Maps the target the AI named to the real answer on the profile, so "Like + type" opens the right one. */
    static String snapTarget(String target, List<String> lines) {
        List<String> t = words(target.replaceFirst("(?i)^(photo )?prompt: ", ""));
        if (t.isEmpty() || t.equals(Arrays.asList("photo"))) return "photo";
        String best = "photo"; double top = 0.6;   // below this it's a guess: use the photo
        for (String l : lines) {
            boolean photo = l.startsWith("Photo prompt: ");
            if (!photo && !l.startsWith("Prompt: ")) continue;
            String body = l.substring(l.indexOf(": ") + 2);
            int a = body.indexOf(". Answer: ");
            String answer = a >= 0 ? body.substring(a + 10).trim() : body.trim();
            Set<String> have = new HashSet<>(words(body));
            int hit = 0;
            for (String w : t) if (have.contains(w)) hit++;
            double score = (double) hit / t.size();
            if (score > top) { top = score; best = answer; }
        }
        return best;
    }
}
