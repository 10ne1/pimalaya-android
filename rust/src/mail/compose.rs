//! # Composition
//!
//! A composer's draft as the RFC 5322 bytes an outbox holds, and a stored
//! message as the envelope and bytes a submission hands over.
//!
//! Built here, not in Java: the wire format is the library layer's
//! business, and header encoding on both sides of JNI would be two places
//! to be wrong. The twin of [`crate::mail::read`], which reads the bytes.
//!
//! A rich draft is Markdown: sent as written for its text/plain part, with
//! an HTML part rendered from it ([`markdown::html`]) as
//! `multipart/alternative`. A draft using no formatting, rich or not, is
//! its text alone: an HTML part repeating it says nothing more.

use std::fmt::Write as _;

use mime::{
    header::marker::{BCC, CC, FROM, SUBJECT, TO},
    tree::cst::MimeCst,
    value::address::MimeAddressList,
};
use serde::Deserialize;

use crate::{
    error::BridgeError,
    mail::{base64, base64_len, header_block, markdown, recipient::Recipient},
};

/// How long a header line may run before it folds (RFC 5322 section
/// 2.1.1 recommends 78, and requires no more than 998).
const MAX_LINE: usize = 78;

/// The most bytes one encoded word may carry, base64 included, so the
/// line it sits on stays under [`MAX_LINE`] (RFC 2047 section 2 caps an
/// encoded word at 75 anyway).
const MAX_ENCODED_WORD: usize = 45;

/// The boundary between a rich message's two parts.
///
/// Fixed, as no quoted-printable line can hold it: an `=` is always
/// encoded or a soft break, never followed by `_` (RFC 2045 section 6.7).
const BOUNDARY: &str = "=_pimalaya_alternative";

/// What the boundary around a message's files starts with; a number no file
/// holds it with follows ([`mixed_boundary`]).
const MIXED: &str = "=_pimalaya_mixed_";

/// What the composer hands over: the envelope, the headers a reader
/// sees, and the text.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Draft {
    /// The sender, as the address alone.
    pub from: String,
    /// The sender's display name, empty when there is none.
    #[serde(default)]
    pub from_name: String,
    /// The recipients, as the composer's field spells them
    /// ([`crate::mail::recipient`]).
    pub to: String,
    /// The carbon copies, comma separated; empty when there are none.
    #[serde(default)]
    pub cc: String,
    /// The blind carbon copies, which reach the envelope and no header.
    #[serde(default)]
    pub bcc: String,
    /// The subject, as typed.
    #[serde(default)]
    pub subject: String,
    /// The text, as typed.
    #[serde(default)]
    pub body: String,
    /// Whether the text is Markdown, sent with its HTML beside it.
    #[serde(default)]
    pub markdown: bool,
    /// Now, as an RFC 5322 date.
    ///
    /// Passed in rather than read here, so composing stays a pure function
    /// of its inputs.
    pub date: String,
    /// The `Message-ID` to stamp it with, angle brackets included.
    pub message_id: String,
    /// The `Message-ID` replied to, angle brackets included, or empty.
    #[serde(default)]
    pub in_reply_to: String,
    /// The thread this reply continues, oldest first, as space separated
    /// msg-ids (RFC 5322 section 3.6.4); empty outside a reply.
    #[serde(default)]
    pub references: String,
    /// Whether it is kept to go on writing rather than sent: it may name no
    /// recipient yet, and reads back as written ([`crate::mail::draft`]).
    #[serde(default)]
    pub unfinished: bool,
    /// The files it goes with, each the path of a part [`crate::mail::part`]
    /// wrote; read by the bridge, so composing stays a pure function.
    #[serde(default)]
    pub attachments: Vec<String>,
}

/// One message about to be handed over: its bytes and its envelope.
///
/// The bytes carry no `Bcc`, as nobody else may learn those recipients;
/// the envelope carries them, the only way a blind copy is neither lost
/// nor disclosed.
pub struct Composed {
    /// The complete RFC 5322 message, headers and body.
    pub message: Vec<u8>,
    /// Who it is from, for `MAIL FROM`.
    pub sender: String,
    /// Everyone it goes to, for one `RCPT TO` each.
    pub recipients: Vec<String>,
}

/// Composes one draft into the RFC 5322 message an outbox holds.
///
/// It keeps its `Bcc` header, as RFC 5322 section 3.6.3 allows a message
/// prepared for sending, so the outbox holds one self-contained document;
/// [`envelope`] strips it at submission.
///
/// `files` are the parts [`Draft::attachments`] names, taken as they are.
pub fn compose(draft: &Draft, files: &[Vec<u8>]) -> Result<Vec<u8>, BridgeError> {
    let sender = Recipient::parse(&draft.from)
        .into_iter()
        .next()
        .ok_or_else(|| BridgeError::from("The message has no sender"))?;
    let sender = Recipient::new(&draft.from_name, &sender.address);

    let to = Recipient::parse(&draft.to);
    let cc = Recipient::parse(&draft.cc);
    let bcc = Recipient::parse(&draft.bcc);
    if !draft.unfinished && to.is_empty() && cc.is_empty() && bcc.is_empty() {
        return Err("The message has no recipient".into());
    }
    if !draft.unfinished
        && let Some(other) = [&to, &cc, &bcc]
            .into_iter()
            .flatten()
            .find(|one| !one.kept())
    {
        return Err(format!("`{}` is not an email address", other.address).into());
    }

    let mut headers = String::new();
    let _ = write!(headers, "Date: {}\r\n", draft.date);
    let _ = write!(headers, "Message-ID: {}\r\n", draft.message_id);
    if !draft.in_reply_to.is_empty() {
        let _ = write!(headers, "In-Reply-To: {}\r\n", draft.in_reply_to);
    }
    // NOTE: one msg-id per line, folded, so a long thread never runs a
    // line past what section 2.1.1 allows.
    let references: Vec<&str> = draft.references.split_whitespace().collect();
    if !references.is_empty() {
        let _ = write!(headers, "References: {}\r\n", references.join("\r\n "));
    }
    headers.push_str(&address_header("From", &[sender]));
    if !to.is_empty() {
        headers.push_str(&address_header("To", &to));
    }
    if !cc.is_empty() {
        headers.push_str(&address_header("Cc", &cc));
    }
    if !bcc.is_empty() {
        headers.push_str(&address_header("Bcc", &bcc));
    }
    headers.push_str(&header("Subject", &draft.subject));
    headers.push_str("MIME-Version: 1.0\r\n");

    let mut message = headers;
    let mixed = (!files.is_empty()).then(|| mixed_boundary(files));
    if let Some(boundary) = &mixed {
        let _ = write!(
            message,
            "Content-Type: multipart/mixed; boundary=\"{boundary}\"\r\n\r\n--{boundary}\r\n"
        );
    }
    if draft.markdown && states_markdown(draft) {
        let _ = write!(
            message,
            "Content-Type: multipart/alternative; boundary=\"{BOUNDARY}\"\r\n\r\n"
        );
        for (kind, text) in [
            ("plain", draft.body.clone()),
            ("html", markdown::html(&draft.body)),
        ] {
            let _ = write!(message, "--{BOUNDARY}\r\n");
            message.push_str(&text_part(kind, &text));
        }
        let _ = write!(message, "--{BOUNDARY}--\r\n");
    } else {
        message.push_str(&text_part("plain", &draft.body));
    }

    // NOTE: the text ends with the line break that opens the next delimiter
    // (RFC 2046 section 5.1.1); a file ends with none.
    let mut message = message.into_bytes();
    if let Some(boundary) = &mixed {
        message.reserve(files.iter().map(|file| file.len() + 64).sum());
        for file in files {
            message.extend_from_slice(format!("--{boundary}\r\n").as_bytes());
            message.extend_from_slice(file);
            message.extend_from_slice(b"\r\n");
        }
        message.extend_from_slice(format!("--{boundary}--\r\n").as_bytes());
    }
    Ok(message)
}

/// A boundary no line of the files opens with, as an attached message may
/// hold files of its own sent by this composer.
fn mixed_boundary(files: &[Vec<u8>]) -> String {
    (0..)
        .map(|number| format!("{MIXED}{number}"))
        .find(|boundary| {
            !files
                .iter()
                .flat_map(|file| file.split(|byte| *byte == b'\n'))
                .filter_map(|line| line.strip_prefix(b"--"))
                .any(|line| line.starts_with(boundary.as_bytes()))
        })
        .unwrap_or_default()
}

/// Whether a rich draft goes with its HTML: it uses formatting, or, while
/// unfinished, holds Markdown syntax the text alone would not tell from
/// what was typed (an escaped `*`).
fn states_markdown(draft: &Draft) -> bool {
    markdown::formatted(&draft.body) || draft.unfinished && !markdown::literal(&draft.body)
}

/// One text part, its headers, the blank line and its body.
fn text_part(kind: &str, text: &str) -> String {
    format!(
        "Content-Type: text/{kind}; charset=utf-8\r\n\
         Content-Transfer-Encoding: quoted-printable\r\n\r\n{}",
        quoted_printable(text)
    )
}

/// One stored message as it is handed over: the envelope its address
/// headers name, and the bytes with the `Bcc` header taken back out.
///
/// The step RFC 5322 section 3.6.3 asks of the sender: blind recipients
/// become `RCPT TO` and leave the document, so no copy received names them.
pub fn envelope(raw: &[u8]) -> Result<Composed, BridgeError> {
    let cst = MimeCst::parse(raw);
    let root = &cst.root;

    let sender = root
        .header::<FROM>()
        .as_ref()
        .and_then(MimeAddressList::first)
        .and_then(|mailbox| mailbox.address.clone())
        .ok_or_else(|| BridgeError::from("The message has no sender"))?;

    let mut recipients = Vec::new();
    for header in [
        root.header::<TO>(),
        root.header::<CC>(),
        root.header::<BCC>(),
    ] {
        recipients.extend(envelope_addresses(header)?);
    }
    if recipients.is_empty() {
        return Err("The message has no recipient".into());
    }

    Ok(Composed {
        message: without_bcc(raw),
        sender,
        recipients,
    })
}

/// One stored message as a `submit` intent hands it over (STORAGE Annex
/// B.2): the envelope its payload states, `from` and `rcpts`, and the
/// bytes with the `Bcc` header taken out (RFC 5322 section 3.6.3).
pub fn stated(raw: &[u8], from: &str, rcpts: &[String]) -> Composed {
    Composed {
        message: without_bcc(raw),
        sender: from.to_string(),
        recipients: rcpts.to_vec(),
    }
}

/// The subject one message's header states, decoded, `None` without one.
pub fn subject(raw: &[u8]) -> Option<String> {
    header_block(raw).root.header::<SUBJECT>()
}

/// The bare addresses of one address header, for the envelope; refuses any
/// mailbox whose address could not be parsed, or misses its domain or what
/// stands before it, so no recipient is dropped in silence nor left for the
/// server to refuse.
fn envelope_addresses(header: Option<MimeAddressList>) -> Result<Vec<String>, BridgeError> {
    let Some(header) = header else {
        return Ok(Vec::new());
    };

    let mut out = Vec::new();
    for mailbox in header.mailboxes() {
        match mailbox
            .address
            .as_deref()
            .filter(|address| !address.is_empty())
        {
            Some(address) if whole(address) => out.push(address.to_string()),
            word => {
                let name = mailbox.name.as_deref().unwrap_or_default();
                let bad = word.unwrap_or(name).trim();
                return Err(match bad.is_empty() {
                    true => BridgeError::from("A recipient is not an email address"),
                    false => BridgeError::from(format!("`{bad}` is not an email address")),
                });
            }
        }
    }
    Ok(out)
}

/// Whether an address has a local part, with no `@` of its own but in quotes,
/// and a domain.
fn whole(address: &str) -> bool {
    address.rsplit_once('@').is_some_and(|(local, domain)| {
        !local.is_empty() && !domain.is_empty() && (quoted(local) || !local.contains('@'))
    })
}

/// Whether a text is one quoted string from end to end.
fn quoted(text: &str) -> bool {
    let inner = text
        .strip_prefix('"')
        .and_then(|rest| rest.strip_suffix('"'));
    inner.is_some_and(|inner| {
        let mut escaped = false;
        for letter in inner.chars() {
            if letter == '"' && !escaped {
                return false;
            }
            escaped = letter == '\\' && !escaped;
        }
        !escaped
    })
}

/// The message with its `Bcc` header and that header's folded
/// continuation lines removed, the body untouched.
///
/// On the bytes rather than by recomposing, as re-encoding would touch the
/// other headers too and the sender's copy would stop matching the sent one.
fn without_bcc(raw: &[u8]) -> Vec<u8> {
    let mut kept = Vec::with_capacity(raw.len());
    let mut read = 0;
    let mut dropping = false;

    for line in raw.split_inclusive(|byte| *byte == b'\n') {
        read += line.len();

        let text = line.strip_suffix(b"\n").unwrap_or(line);
        let text = text.strip_suffix(b"\r").unwrap_or(text);

        // NOTE: past the blank line, a line starting with `Bcc:` is body.
        if text.is_empty() {
            kept.extend_from_slice(&raw[read - line.len()..]);
            return kept;
        }

        let folded = matches!(text.first(), Some(b' ' | b'\t'));
        if !folded {
            dropping = text.len() >= 4 && text[..4].eq_ignore_ascii_case(b"bcc:");
        }
        if !dropping {
            kept.extend_from_slice(line);
        }
    }

    kept
}

/// One header line: the name, the value encoded where it has to be, and
/// the folds that keep it inside [`MAX_LINE`].
fn header(name: &str, value: &str) -> String {
    fold_header(name, &encode_words(value))
}

/// One address-list header: each recipient encoded on its own, the comma
/// left outside any encoded word so the list stays split at every recipient.
fn address_header(name: &str, recipients: &[Recipient]) -> String {
    let mut words = Vec::new();
    for (index, recipient) in recipients.iter().enumerate() {
        let mut encoded = recipient.words();
        if index + 1 < recipients.len()
            && let Some(last) = encoded.last_mut()
        {
            last.push(',');
        }
        words.extend(encoded);
    }
    fold_header(name, &words)
}

/// Joins already-encoded header words under `name`, folding within [`MAX_LINE`].
fn fold_header(name: &str, words: &[String]) -> String {
    let mut line = String::from(name);
    line.push(':');

    let mut width = line.len();
    for word in words {
        // NOTE: the fold's space belongs to the value (RFC 5322 section
        // 2.2.3), so it is written before the word either way, the CRLF
        // going before it.
        if width + 1 + word.len() > MAX_LINE {
            line.push_str("\r\n");
            width = 0;
        }
        line.push(' ');
        line.push_str(word);
        width += 1 + word.len();
    }

    line.push_str("\r\n");
    line
}

/// The value split into the words a header folds between, each one
/// already RFC 2047 encoded where it carries anything outside US-ASCII.
///
/// Word by word, so one non-ASCII name among ASCII ones leaves the rest
/// readable, as section 5 asks and a client with no decoder still shows.
pub fn encode_words(value: &str) -> Vec<String> {
    let mut words = Vec::new();
    let mut pending = String::new();

    for word in value.split_whitespace() {
        if word.is_ascii() {
            if !pending.is_empty() {
                words.extend(encoded_words(&pending));
                pending.clear();
            }
            words.push(word.to_string());
            continue;
        }

        // NOTE: adjacent words needing encoding share one run, the space
        // inside it, as a decoder drops the whitespace between two encoded
        // words (RFC 2047 section 6.2).
        if !pending.is_empty() {
            pending.push(' ');
        }
        pending.push_str(word);
    }

    if !pending.is_empty() {
        words.extend(encoded_words(&pending));
    }
    words
}

/// One run of non-ASCII text as RFC 2047 base64 encoded words, split so
/// no word runs past [`MAX_ENCODED_WORD`] and no split lands inside a
/// character.
pub fn encoded_words(text: &str) -> Vec<String> {
    let mut words = Vec::new();
    let mut chunk = String::new();

    for character in text.chars() {
        // NOTE: measured encoded, as the cap is, and per character, as a
        // word cutting one in half would decode to nothing legible.
        if base64_len(chunk.len() + character.len_utf8()) > MAX_ENCODED_WORD && !chunk.is_empty() {
            words.push(format!("=?UTF-8?B?{}?=", base64(chunk.as_bytes())));
            chunk.clear();
        }
        chunk.push(character);
    }

    if !chunk.is_empty() {
        words.push(format!("=?UTF-8?B?{}?=", base64(chunk.as_bytes())));
    }
    words
}

/// The body as quoted-printable (RFC 2045 section 6.7): readable where
/// it is ASCII, encoded where it is not, and never a line past 76.
fn quoted_printable(body: &str) -> String {
    let mut encoded = String::with_capacity(body.len());
    let mut width = 0;

    for line in body.split('\n') {
        let line = line.strip_suffix('\r').unwrap_or(line);
        let bytes = line.as_bytes();
        for (index, byte) in bytes.iter().enumerate() {
            let trailing = *byte == b' ' && index + 1 == bytes.len();
            let literal = !trailing && matches!(byte, 32..=60 | 62..=126);
            let piece = match literal {
                true => String::from(char::from(*byte)),
                false => format!("={byte:02X}"),
            };

            // NOTE: the soft break's `=` must fit within the 76 too.
            if width + piece.len() > 75 {
                encoded.push_str("=\r\n");
                width = 0;
            }
            encoded.push_str(&piece);
            width += piece.len();
        }

        encoded.push_str("\r\n");
        width = 0;
    }
    encoded
}

#[cfg(test)]
mod tests {
    use mime::{header::marker::SUBJECT, tree::cst::MimeCst};

    use crate::mail::{compose::*, part, unbase64};

    fn draft() -> Draft {
        Draft {
            from: "ada@example.org".into(),
            from_name: String::new(),
            to: "bob@example.com".into(),
            cc: String::new(),
            bcc: String::new(),
            subject: "Hello".into(),
            body: "Hi there".into(),
            markdown: false,
            date: "Mon, 5 Jan 2026 09:00:00 +0000".into(),
            message_id: "<abc@pimalaya>".into(),
            in_reply_to: String::new(),
            references: String::new(),
            unfinished: false,
            attachments: Vec::new(),
        }
    }

    fn text(draft: &Draft) -> String {
        String::from_utf8(compose(draft, &[]).unwrap()).unwrap()
    }

    /// The value of one header, unfolded back into one line.
    fn header_of(message: &str, name: &str) -> String {
        let mut value = String::new();
        let mut inside = false;

        for line in message.lines() {
            if line.starts_with(name) {
                inside = true;
                value.push_str(line.trim_start_matches(name).trim_start_matches(':').trim());
                continue;
            }
            if inside {
                if !line.starts_with(' ') && !line.starts_with('\t') {
                    break;
                }
                value.push(' ');
                value.push_str(line.trim());
            }
        }
        value
    }

    #[test]
    fn a_plain_draft_composes_the_headers_a_reader_needs() {
        let message = text(&draft());

        assert!(message.contains("Date: Mon, 5 Jan 2026 09:00:00 +0000\r\n"));
        assert!(message.contains("Message-ID: <abc@pimalaya>\r\n"));
        assert!(message.contains("From: ada@example.org\r\n"));
        assert!(message.contains("To: bob@example.com\r\n"));
        assert!(message.contains("Subject: Hello\r\n"));
        assert!(message.ends_with("\r\n\r\nHi there\r\n"));

        let composed = envelope(message.as_bytes()).unwrap();
        assert_eq!(composed.sender, "ada@example.org");
        assert_eq!(composed.recipients, ["bob@example.com"]);
    }

    /// Read by the parser a recipient's client stands for, its text apart.
    #[test]
    fn files_follow_the_text_plain_or_rich() {
        let pdf = part::file("a.pdf", "application/pdf", vec![0, 1, 2]).unwrap();
        let empty = part::file("empty", "", Vec::new()).unwrap();
        for (body, markdown) in [("Hi there", false), ("Hi **there**", true), ("", true)] {
            let mut draft = draft();
            draft.body = body.into();
            draft.markdown = markdown;
            draft.bcc = "hidden@example.com".into();

            let message = compose(&draft, &[pdf.clone(), empty.clone()]).unwrap();
            let sent = envelope(&message).unwrap();
            assert_eq!(sent.recipients, ["bob@example.com", "hidden@example.com"]);
            let text = String::from_utf8(sent.message.clone()).unwrap();
            assert!(!text.contains("hidden"));
            assert!(text.contains("Content-Type: multipart/mixed; boundary="));

            let cst = MimeCst::parse(&sent.message);
            let parts = &cst.root.body.multipart().unwrap().parts;
            assert_eq!(parts.len(), 3);
            assert_eq!(part::content(&parts[1].entity.to_bytes()), [0, 1, 2]);
            assert_eq!(part::content(&parts[2].entity.to_bytes()), b"");
            let read = crate::mail::read::parse(&sent.message).unwrap();
            assert_eq!(read.attachments.len(), 2);
            assert_eq!(read.attachments[0].name, "a.pdf");
            assert_eq!(read.kind, if body.contains('*') { "html" } else { "plain" });
        }
    }

    #[test]
    fn a_file_holding_the_boundary_moves_it() {
        let inner = compose(&draft(), &[part::file("a", "", vec![1]).unwrap()]).unwrap();
        let mut attached = b"Content-Type: message/rfc822\r\n\r\n".to_vec();
        attached.extend_from_slice(&inner);
        let message = compose(&draft(), &[attached.clone()]).unwrap();
        assert!(text_of(&message).contains("boundary=\"=_pimalaya_mixed_1\""));
        let cst = MimeCst::parse(&message);
        let parts = &cst.root.body.multipart().unwrap().parts;
        assert_eq!(parts.len(), 2);
        assert_eq!(parts[1].entity.to_bytes(), attached);
    }

    fn text_of(message: &[u8]) -> String {
        String::from_utf8(message.to_vec()).unwrap()
    }

    #[test]
    fn a_reply_names_its_parent_and_its_thread() {
        let mut reply = draft();
        reply.in_reply_to = "<parent@example.com>".into();
        reply.references = "<root@example.com> <parent@example.com>".into();

        let message = text(&reply);
        assert!(message.contains("In-Reply-To: <parent@example.com>\r\n"));
        assert_eq!(
            header_of(&message, "References"),
            "<root@example.com> <parent@example.com>"
        );
        assert!(!text(&draft()).contains("In-Reply-To"));
    }

    #[test]
    fn a_blind_copy_waits_in_the_message_and_leaves_it_at_the_submission() {
        let mut draft = draft();
        draft.cc = "cc@example.com".into();
        draft.bcc = "hidden@example.com, second@example.com".into();

        // NOTE: the outbox holds the blind recipients (RFC 5322 section
        // 3.6.3), as nothing else remembers them until the message goes out.
        let queued = text(&draft);
        assert!(queued.contains("Bcc: hidden@example.com, second@example.com\r\n"));

        let composed = envelope(queued.as_bytes()).unwrap();
        let sent = String::from_utf8(composed.message).unwrap();

        assert!(sent.contains("Cc: cc@example.com\r\n"));
        assert!(
            !sent.contains("hidden@example.com"),
            "a blind copy must not be named in what the recipients receive"
        );
        assert!(sent.ends_with("\r\n\r\nHi there\r\n"), "the body survived");
        assert_eq!(
            composed.recipients,
            [
                "bob@example.com",
                "cc@example.com",
                "hidden@example.com",
                "second@example.com"
            ]
        );
    }

    #[test]
    fn a_folded_blind_copy_leaves_with_its_continuation_lines() {
        let mut draft = draft();
        draft.bcc = (0..12)
            .map(|index| format!("blind{index}@example.org"))
            .collect::<Vec<_>>()
            .join(", ");

        let queued = text(&draft);
        assert!(queued.contains("Bcc: "), "expected the header");
        assert!(queued.contains("\r\n "), "expected a fold to strip past");

        let composed = envelope(queued.as_bytes()).unwrap();
        let sent = String::from_utf8(composed.message).unwrap();

        assert!(
            !sent.contains("blind"),
            "a folded blind copy must not leave half a header behind"
        );
        assert!(sent.contains("To: bob@example.com\r\n"), "kept the rest");
        assert_eq!(composed.recipients.len(), 13);
    }

    /// What `header` writes, folded and encoded, a reader decodes back.
    #[test]
    fn an_encoded_header_decodes_back_to_what_was_written() {
        for original in [
            "Réunion générale",
            "Re: déjeuner tomorrow",
            "déjeuner à côté données réunion générale prévue",
            "Ada Lovelace",
            "Ada Løvelace",
        ] {
            let written = format!("{}\r\n", header("Subject", original));
            let subject = MimeCst::parse(written.as_bytes()).root.header::<SUBJECT>();

            assert_eq!(
                subject.as_deref(),
                Some(original),
                "round trip of {original:?}"
            );
        }
    }

    #[test]
    fn a_body_line_that_reads_like_a_header_is_left_alone() {
        let mut draft = draft();
        draft.body = "Bcc: not a header, just text".into();

        let composed = envelope(text(&draft).as_bytes()).unwrap();
        let sent = String::from_utf8(composed.message).unwrap();

        assert!(sent.ends_with("\r\n\r\nBcc: not a header, just text\r\n"));
    }

    #[test]
    fn a_non_ascii_header_is_encoded_and_the_ascii_around_it_is_not() {
        let mut draft = draft();
        draft.subject = "Re: déjeuner tomorrow".into();
        draft.from_name = "Ada".into();

        let message = text(&draft);
        assert!(message.contains("From: Ada <ada@example.org>\r\n"));
        assert!(message.contains("Subject: Re: =?UTF-8?B?ZMOpamV1bmVy?= tomorrow\r\n"));
    }

    /// A split run carries its spaces inside the encoding, as a decoder
    /// drops those between encoded words (RFC 2047 section 6.2).
    #[test]
    fn a_run_too_long_for_one_encoded_word_splits_and_decodes_back_whole() {
        let mut draft = draft();
        draft.subject = "déjeuner à côté données réunion générale prévue".into();

        let subject = header_of(&text(&draft), "Subject");
        let mut decoded = String::new();
        for word in subject.split(' ') {
            match word
                .strip_prefix("=?UTF-8?B?")
                .and_then(|w| w.strip_suffix("?="))
            {
                Some(encoded) => {
                    decoded.push_str(&String::from_utf8(unbase64(encoded).unwrap()).unwrap())
                }
                None => {
                    decoded.push(' ');
                    decoded.push_str(word);
                    decoded.push(' ');
                }
            }
        }
        assert!(subject.contains("?= =?UTF-8?B?"), "expected a split run");
        assert_eq!(decoded.trim(), draft.subject);
    }

    #[test]
    fn a_long_header_folds_and_no_line_runs_past_the_limit() {
        let mut draft = draft();
        draft.to = (0..12)
            .map(|index| format!("person{index}@example.org"))
            .collect::<Vec<_>>()
            .join(", ");

        let message = text(&draft);
        for line in message.lines() {
            assert!(line.len() <= MAX_LINE, "line too long: {line}");
        }
        assert!(message.contains("\r\n "), "expected a fold");
        assert_eq!(header_of(&message, "To"), draft.to);
    }

    #[test]
    fn a_body_is_quoted_printable_and_never_runs_past_seventy_six() {
        let mut draft = draft();
        draft.body = format!("café\n{}", "x".repeat(200));

        let message = text(&draft);
        assert!(message.contains("caf=C3=A9\r\n"));
        for line in message.lines() {
            assert!(line.len() <= 76, "line too long: {line}");
        }
    }

    /// What a named recipient's header says, by this parser and by eye.
    #[test]
    fn a_recipient_goes_out_under_its_name() {
        for (to, written) in [
            (
                "Bob Lee <bob@example.com>, ann@example.com",
                "Bob Lee <bob@example.com>, ann@example.com",
            ),
            (
                "\"Doe, Jane\" <jane@example.com>",
                "\"Doe, Jane\" <jane@example.com>",
            ),
            (
                "J. Doe (ACME) <jane@example.com>",
                "\"J. Doe (ACME)\" <jane@example.com>",
            ),
            (
                "Léa Martin <lea@example.com>",
                "=?UTF-8?B?TMOpYQ==?= Martin <lea@example.com>",
            ),
            (
                "\"Martin, Léa\" <lea@example.com>",
                "=?UTF-8?B?TWFydGluLCBMw6lh?= <lea@example.com>",
            ),
            (
                "=?UTF-8?B?eA==?= <x@example.com>",
                "=?UTF-8?B?PT9VVEYtOD9CP2VBPT0/PQ==?= <x@example.com>",
            ),
        ] {
            let mut draft = draft();
            draft.to = to.into();
            let message = text(&draft);
            assert_eq!(header_of(&message, "To"), written);

            let list = MimeCst::parse(message.as_bytes())
                .root
                .header::<TO>()
                .unwrap();
            let read: Vec<_> = list
                .mailboxes()
                .map(|one| {
                    let name = one.name.as_deref().unwrap_or_default();
                    Recipient::new(name, one.address.as_deref().unwrap())
                })
                .collect();
            assert_eq!(read, Recipient::parse(to));
        }
    }

    #[test]
    fn a_sender_name_with_a_comma_is_one_sender() {
        let mut draft = draft();
        draft.from_name = "Lovelace, Ada".into();
        let message = text(&draft);
        assert!(message.contains("From: \"Lovelace, Ada\" <ada@example.org>\r\n"));
        let composed = envelope(message.as_bytes()).unwrap();
        assert_eq!(composed.sender, "ada@example.org");
    }

    #[test]
    fn a_long_list_of_names_folds_within_the_limit() {
        let mut draft = draft();
        draft.to = (0..12)
            .map(|index| format!("\"Person, Number {index}\" <person{index}@example.org>"))
            .collect::<Vec<_>>()
            .join(", ");
        let message = text(&draft);
        for line in message.lines() {
            assert!(line.len() <= MAX_LINE, "line too long: {line}");
        }
        assert_eq!(header_of(&message, "To"), draft.to);
        assert_eq!(envelope(message.as_bytes()).unwrap().recipients.len(), 12);
    }

    /// Named, it would parse as an address and be handed to the server.
    #[test]
    fn a_named_recipient_that_is_no_address_goes_as_one_typed_alone() {
        let mut draft = draft();
        for (to, typed) in [
            ("bob", "bob"),
            ("Bob <bob>", "bob"),
            ("José <jösé@example.com>", "jösé@example.com"),
        ] {
            draft.to = to.into();
            let refused = envelope(text(&draft).as_bytes()).err().unwrap();
            assert_eq!(
                refused.message,
                format!("`{typed}` is not an email address")
            );
        }
    }

    #[test]
    fn an_address_missing_a_side_is_refused() {
        for (to, typed) in [
            ("bob@", "bob@"),
            ("Bob <bob@>", "bob@"),
            ("@example.com", "@example.com"),
            ("Bob <@example.com>", "@example.com"),
            ("@", "@"),
            ("ann@bob@example.com", "ann@bob@example.com"),
            ("\"a\"@b@example.com", "\"a\"@b@example.com"),
            ("Bob <\"a\"@\"b\"@example.com>", "\"a\"@\"b\"@example.com"),
        ] {
            let mut draft = draft();
            draft.to = to.into();
            let refused = envelope(text(&draft).as_bytes()).err().expect(to);
            assert_eq!(
                refused.message,
                format!("`{typed}` is not an email address")
            );
        }
    }

    /// The header would send it elsewhere, or to nobody, unsaid.
    #[test]
    fn a_recipient_its_header_reads_otherwise_is_refused() {
        for (to, typed) in [
            ("<ann lee@example.com>", "ann lee@example.com"),
            ("Ann <ann lee@example.com>", "ann lee@example.com"),
            ("bob@example.com, ann@example.com:", "ann@example.com:"),
            (
                "bob@example.com, ann(lee)@example.com",
                "ann(lee)@example.com",
            ),
        ] {
            let mut draft = draft();
            draft.to = to.into();
            let refused = compose(&draft, &[]).expect_err(to);
            assert_eq!(
                refused.message,
                format!("`{typed}` is not an email address")
            );
            draft.unfinished = true;
            assert!(compose(&draft, &[]).is_ok(), "{to}");
        }
        let mut draft = draft();
        draft.to = "\"ann lee\"@example.com, \"a@b\"@example.com, Bob <\"b, c\"@example.com>, \
                    O'Hara+x/y=z@Sub.Example.com, root@[192.0.2.1], root@localhost"
            .into();
        let message = text(&draft);
        assert_eq!(
            envelope(message.as_bytes()).unwrap().recipients,
            [
                "\"ann lee\"@example.com",
                "\"a@b\"@example.com",
                "\"b, c\"@example.com",
                "O'Hara+x/y=z@Sub.Example.com",
                "root@[192.0.2.1]",
                "root@localhost"
            ]
        );
    }

    #[test]
    fn a_draft_with_nobody_to_send_to_is_refused() {
        let mut draft = draft();
        draft.to = "  ,  ".into();

        assert!(compose(&draft, &[]).is_err());
    }

    #[test]
    fn a_rich_draft_sends_its_markdown_beside_its_html() {
        let mut draft = draft();
        draft.markdown = true;
        draft.body = "See **this** [page](https://example.org)".into();
        let raw = compose(&draft, &[]).unwrap();

        let cst = MimeCst::parse(&raw);
        let lists = cst.root.body_lists();
        assert_eq!(
            lists.text[0].text().unwrap(),
            "See **this** [page](https://example.org)"
        );
        let html = lists.html[0].text().unwrap();
        assert!(html.contains("<strong>this</strong>"));
        assert!(html.contains("<a href=\"https://example.org\">page</a>"));
        assert!(
            String::from_utf8(raw)
                .unwrap()
                .contains("multipart/alternative")
        );
    }

    #[test]
    fn a_rich_draft_with_no_formatting_is_its_text_alone() {
        let mut draft = draft();
        draft.markdown = true;
        let message = text(&draft);

        assert!(!message.contains("multipart"));
        assert!(message.ends_with("\r\n\r\nHi there\r\n"));
    }

    #[test]
    fn a_non_ascii_recipient_leaves_its_comma_outside_the_encoded_word() {
        let mut draft = draft();
        draft.from_name = "Léa, M.".into();
        draft.to = "ann@example.com, jösé@example.com, bob@example.com".into();
        draft.cc = "jösé@example.com, rémi@example.com".into();

        let message = text(&draft);
        assert_eq!(
            header_of(&message, "To"),
            "ann@example.com, =?UTF-8?B?asO2c8OpQGV4YW1wbGUuY29t?=, bob@example.com"
        );
        assert_eq!(
            header_of(&message, "Cc"),
            "=?UTF-8?B?asO2c8OpQGV4YW1wbGUuY29t?=, =?UTF-8?B?csOpbWlAZXhhbXBsZS5jb20=?="
        );
        let cst = MimeCst::parse(message.as_bytes());
        let from = cst.root.header::<FROM>().unwrap();
        assert_eq!(from.first().unwrap().name.as_deref(), Some("Léa, M."));
        assert_eq!(
            from.first().unwrap().address.as_deref(),
            Some("ada@example.org")
        );
        for line in message.lines() {
            assert!(line.len() <= MAX_LINE, "line too long: {line}");
        }
    }

    #[test]
    fn an_unparsed_recipient_refuses_the_envelope_and_names_it() {
        let mut to_bad = draft();
        to_bad.to = "ann@example.com, jösé@example.com".into();
        let err = envelope(text(&to_bad).as_bytes()).err().unwrap();
        assert!(err.message.contains("jösé@example.com"), "{}", err.message);
        assert!(
            err.message.contains("is not an email address"),
            "{}",
            err.message
        );

        let mut cc_bad = draft();
        cc_bad.cc = "jösé@example.com".into();
        let err = envelope(text(&cc_bad).as_bytes()).err().unwrap();
        assert!(err.message.contains("jösé@example.com"), "{}", err.message);

        let mut bcc_bad = draft();
        bcc_bad.bcc = "\"Doe".into();
        let err = envelope(text(&bcc_bad).as_bytes()).err().unwrap();
        assert!(err.message.contains("Doe"), "{}", err.message);

        let mut alone = draft();
        alone.to = "jösé@example.com".into();
        let err = envelope(text(&alone).as_bytes()).err().unwrap();
        assert!(err.message.contains("jösé@example.com"), "{}", err.message);

        to_bad.unfinished = true;
        assert!(compose(&to_bad, &[]).is_ok(), "a draft may still be saved");
    }

    #[test]
    fn envelope_keeps_groups_display_names_and_empty_error() {
        let group =
            b"From: Ada <ada@example.org>\r\nTo: team: a@example.com, b@example.com;\r\n\r\nHi\r\n";
        let composed = envelope(group).unwrap();
        assert_eq!(composed.recipients, vec!["a@example.com", "b@example.com"]);

        let named = b"From: Ada <ada@example.org>\r\nTo: Bob <bob@example.com>, \"Doe, Jane\" <jane@example.com>\r\n\r\nHi\r\n";
        let composed = envelope(named).unwrap();
        assert_eq!(
            composed.recipients,
            vec!["bob@example.com", "jane@example.com"]
        );

        let empty = b"From: ada@example.org\r\n\r\nHi\r\n";
        let err = envelope(empty).err().unwrap();
        assert_eq!(err.message, "The message has no recipient");
    }

    #[test]
    fn trailing_spaces_survive_quoted_printable_within_line_limit() {
        let seventy_five = format!("{} ", "a".repeat(74));
        let seventy_six = format!("{} ", "a".repeat(75));
        for body in [
            "-- \nsig".to_string(),
            seventy_five,
            seventy_six,
            "   \n \n".to_string(),
            "hello ".to_string(),
            "two words  ".to_string(),
        ] {
            let mut d = draft();
            d.body = body.clone();
            let raw = compose(&d, &[]).unwrap();
            let wire = String::from_utf8(raw.clone()).unwrap();
            let (_, body_wire) = wire.split_once("\r\n\r\n").unwrap();
            for line in body_wire.lines() {
                assert!(
                    line.len() <= 76,
                    "body line too long ({}): {line}",
                    line.len()
                );
                assert!(
                    !line.ends_with(' '),
                    "bare trailing space on wire line: {line:?}"
                );
            }
            let cst = MimeCst::parse(&raw);
            let mut decoded = cst.root.text().unwrap().replace("\r\n", "\n");
            assert!(decoded.ends_with('\n'));
            decoded.pop();
            assert_eq!(decoded, body, "round-trip for {body:?}");
        }

        let mut mid = draft();
        mid.body = "hello world".into();
        let wire = text(&mid);
        assert!(
            wire.ends_with("\r\n\r\nhello world\r\n"),
            "interior space stays bare: {wire:?}"
        );
    }
}
