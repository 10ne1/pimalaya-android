//! # Drafts
//!
//! A stored draft back as the composer's fields, to go on writing it.
//!
//! The twin of [`crate::mail::compose`] for an unfinished message. Drafts
//! come from other clients too, and the composer holds text or its own
//! Markdown, and files, but no other HTML: one it would lose part of when
//! saving again is told apart rather than opened short.

use mime::{
    header::{
        marker::{BCC, CC, FROM, IN_REPLY_TO, MimeHeaderMarker, REFERENCES, SUBJECT, TO},
        spec::MimeHeaderForm,
    },
    tree::{cst::MimeCst, entity::MimeEntity},
    value::{MimeHeaderValue, address::MimeAddressList},
};
use serde::Serialize;

use crate::mail::{markdown, part, recipient::Recipient};

/// One draft as the composer's fields.
#[derive(Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Reopened {
    /// The sender's address, without its name.
    pub from: String,
    /// The recipients, as the composer's field spells them
    /// ([`crate::mail::recipient`]); empty for none yet.
    pub to: String,
    /// The carbon copies.
    pub cc: String,
    /// The blind carbon copies.
    pub bcc: String,
    /// The decoded subject.
    pub subject: String,
    /// The text, Markdown when [`Self::format`] is `markdown`.
    pub body: String,
    /// `markdown`, `plain`, or `either` for a text reading the same as both.
    pub format: &'static str,
    /// The `Message-ID` replied to, angle brackets included, or empty.
    pub in_reply_to: String,
    /// The thread a reply continues, space separated, or empty.
    pub references: String,
    /// The files it goes with, in order.
    pub attachments: Vec<Attached>,
}

/// One file of a draft.
#[derive(Debug, PartialEq, Serialize)]
pub struct Attached {
    /// The file name, empty when the part names none.
    pub name: String,
    /// The media type, lowercased; empty when unstated.
    pub mime: String,
    /// The decoded size in octets.
    pub size: usize,
    /// The path its part was written to, by the bridge.
    pub path: String,
    /// The complete part, as [`crate::mail::compose`] takes it back.
    #[serde(skip)]
    pub part: Vec<u8>,
}

/// Reads one draft back, [`None`] when the composer cannot hold all of it.
///
/// The line break a message ends with is no part of the text; inside a
/// multipart it is the delimiter's (RFC 2046 section 5.1.1), so the parse
/// left it out already.
pub fn reopen(raw: &[u8]) -> Option<Reopened> {
    let cst = MimeCst::parse(raw);
    let root = &cst.root;

    let mixed = root
        .body
        .multipart()
        .filter(|_| root.content_type().is("multipart", "mixed"));
    let (written, attachments) = match mixed {
        None => (written(root, true)?, Vec::new()),
        Some(multipart) => {
            // NOTE: cut short, as by a lost download: what is missing would
            // be dropped unsaid.
            if multipart.close.is_empty() {
                return None;
            }
            let mut parts = multipart.parts.iter().map(|part| &part.entity).peekable();
            let text = parts.next_if(|first| {
                first.content_type().is_top("multipart") || !part::attached(first)
            });
            let written = match text {
                Some(text) => written(text, false)?,
                None => (String::new(), "either"),
            };
            (written, parts.map(attachment).collect::<Option<_>>()?)
        }
    };
    let (body, format) = written;

    Some(Reopened {
        from: recipients::<FROM>(root, false),
        to: recipients::<TO>(root, true),
        cc: recipients::<CC>(root, true),
        bcc: recipients::<BCC>(root, true),
        subject: root.header::<SUBJECT>().unwrap_or_default(),
        body,
        format,
        in_reply_to: ids(root.header::<IN_REPLY_TO>()),
        references: ids(root.header::<REFERENCES>()),
        attachments,
    })
}

/// The text of the message, or of the part holding it, and its format, `whole`
/// when it ends the message.
fn written(root: &MimeEntity<'_>, whole: bool) -> Option<(String, &'static str)> {
    let Some(multipart) = root.body.multipart() else {
        let mut body = text(root, "plain")?;
        if whole && body.ends_with('\n') {
            body.pop();
        }
        let format = match markdown::literal(&body) {
            true => "either",
            false => "plain",
        };
        return Some((body, format));
    };
    let [plain, html] = multipart.parts.as_slice() else {
        return None;
    };
    let body = text(&plain.entity, "plain")?;
    let html = text(&html.entity, "html")?;
    let ours = root.content_type().is("multipart", "alternative")
        && html.trim() == markdown::html(&body).trim();
    ours.then_some((body, "markdown"))
}

/// One further part as a file of the draft, [`None`] for more of the message
/// itself, a multipart, or a part that would not go out as it came.
pub fn attachment(entity: &MimeEntity<'_>) -> Option<Attached> {
    if entity.content_type().is_top("multipart") || !part::attached(entity) {
        return None;
    }
    let said = part::said(entity);
    Some(Attached {
        name: said.name,
        mime: said.mime,
        size: said.size,
        path: String::new(),
        part: part::carried(entity)?,
    })
}

/// One `text/<kind>` part's text, its lines ending in a line feed alone;
/// [`None`] for any other part, an attached text among them.
fn text(part: &MimeEntity<'_>, kind: &str) -> Option<String> {
    let attached = part.attachment_name().is_some()
        || part
            .disposition()
            .is_some_and(|disposition| disposition.kind.eq_ignore_ascii_case("attachment"));
    if attached || part.body.multipart().is_some() || !part.content_type().is("text", kind) {
        return None;
    }
    Some(part.text()?.replace("\r\n", "\n"))
}

/// A header's recipients, as the composer's fields spell them, with their
/// names or as addresses alone.
///
/// A mailbox the parser takes no address from keeps its decoded name; when the
/// address list yields nothing from a non-blank header, its decoded text is
/// kept so saving a draft again never drops what was typed.
fn recipients<M: MimeHeaderMarker<Value = MimeAddressList>>(
    root: &MimeEntity<'_>,
    named: bool,
) -> String {
    let items: Vec<String> = root
        .header::<M>()
        .into_iter()
        .flat_map(|list| list.mailboxes().cloned().collect::<Vec<_>>())
        .filter_map(|mailbox| {
            let name = mailbox.name.filter(|name| !name.is_empty());
            match mailbox.address.filter(|address| !address.is_empty()) {
                Some(address) => {
                    let name = name.filter(|_| named).unwrap_or_default();
                    Some(Recipient::new(&name, &address).to_string())
                }
                None => name,
            }
        })
        .collect();
    if !items.is_empty() {
        return items.join(", ");
    }
    match root
        .header
        .get(&M::KIND)
        .map(|field| field.read_as(MimeHeaderForm::Text))
    {
        Some(MimeHeaderValue::Text(text)) => text.trim().to_string(),
        _ => String::new(),
    }
}

/// A header's msg-ids, each in its angle brackets, space separated.
fn ids(header: Option<Vec<String>>) -> String {
    header
        .unwrap_or_default()
        .iter()
        .map(|id| format!("<{id}>"))
        .collect::<Vec<_>>()
        .join(" ")
}

#[cfg(test)]
mod tests {
    use crate::mail::{
        compose::{Draft, compose},
        draft::*,
    };

    fn draft(body: &str, markdown: bool) -> Draft {
        Draft {
            from: "ada@example.org".into(),
            from_name: "Ada".into(),
            to: "Bob Lee <bob@example.com>, carol@example.com".into(),
            cc: "\"Doe, Dan\" <dan@example.com>".into(),
            bcc: "Ève Noël <eve@example.com>".into(),
            subject: "Déjeuner à midi".into(),
            body: body.into(),
            markdown,
            date: "Mon, 5 Jan 2026 09:00:00 +0000".into(),
            message_id: "<abc@example.org>".into(),
            in_reply_to: "<b@example.com>".into(),
            references: "<a@example.com> <b@example.com>".into(),
            unfinished: true,
            attachments: Vec::new(),
        }
    }

    fn again(draft: &Draft) -> Option<Reopened> {
        reopen(&compose(draft, &[]).unwrap())
    }

    #[test]
    fn every_field_comes_back() {
        let written = draft("Come at **noon**, Léa\n\n- bread\n- wine\n", true);
        let read = again(&written).unwrap();
        assert_eq!(read.from, written.from);
        assert_eq!(read.to, written.to);
        assert_eq!(read.cc, written.cc);
        assert_eq!(read.bcc, written.bcc);
        assert_eq!(read.subject, written.subject);
        assert_eq!(read.body, written.body);
        assert_eq!(read.format, "markdown");
        assert_eq!(read.in_reply_to, written.in_reply_to);
        assert_eq!(read.references, written.references);
    }

    #[test]
    fn the_text_keeps_its_lines_and_its_syntax() {
        for (body, markdown, format) in [
            ("\n\n> what was said\n", true, "markdown"),
            ("2\\*3 \\# \\_", true, "markdown"),
            ("2*3 is *six*\n\n", false, "plain"),
            ("Hi,\n\nsee you", true, "either"),
            ("Hi,\n\nsee you", false, "either"),
            ("Hi\n\n-- \nAda", false, "plain"),
            ("Hi\n\n-- \nAda", true, "markdown"),
            ("", true, "either"),
        ] {
            let read = again(&draft(body, markdown)).unwrap();
            assert_eq!((read.body.as_str(), read.format), (body, format));
        }
    }

    #[test]
    fn a_message_just_begun_is_a_draft() {
        let mut begun = draft("Hi", false);
        for field in [
            &mut begun.to,
            &mut begun.cc,
            &mut begun.bcc,
            &mut begun.subject,
        ] {
            field.clear();
        }
        let read = again(&begun).unwrap();
        assert_eq!((read.to.as_str(), read.subject.as_str()), ("", ""));

        begun.unfinished = false;
        assert!(compose(&begun, &[]).is_err(), "never sent to nobody");
    }

    #[test]
    fn what_the_composer_cannot_hold_is_not_opened() {
        let alternative = |plain: &str, html: &str| {
            format!(
                "Subject: x\r\nContent-Type: multipart/alternative; boundary=b\r\n\r\n\
                 --b\r\nContent-Type: text/plain\r\n\r\n{plain}\r\n\
                 --b\r\nContent-Type: text/html\r\n\r\n{html}\r\n--b--\r\n"
            )
        };
        let mixed = |rest: &str| {
            format!(
                "Content-Type: multipart/mixed; boundary=m\r\n\r\n\
                 --m\r\nContent-Type: text/plain\r\n\r\nHi\r\n{rest}"
            )
        };
        for raw in [
            alternative("Hi", "<p style=\"color:red\">Hi</p>"),
            "Content-Type: text/html\r\n\r\n<p>Hi</p>\r\n".to_string(),
            mixed("--m\r\nContent-Type: text/plain\r\n\r\nmore text\r\n--m--\r\n"),
            mixed("--m\r\nContent-Type: text/html\r\n\r\n<p>more</p>\r\n--m--\r\n"),
            mixed("--m\r\nContent-Type: image/png\r\n\r\ncut short"),
            mixed(
                "--m\r\nContent-Type: multipart/mixed; boundary=n\r\n\
                 Content-Disposition: attachment\r\n\r\n\
                 --n\r\n\r\nx\r\n--n--\r\n--m--\r\n",
            ),
            mixed(
                "--m\r\nContent-Type: message/rfc822\r\n\r\n\
                 Subject: \u{e9}\r\n\r\nHi\r\n--m--\r\n",
            ),
            mixed("--m--\r\n").replace("text/plain", "text/html"),
            "Content-Disposition: attachment; filename=\"a.txt\"\r\n\r\nHi\r\n".to_string(),
        ] {
            assert_eq!(reopen(raw.as_bytes()), None, "{raw}");
        }
    }

    #[test]
    fn files_come_back_the_same_save_after_save() {
        let files = [
            part::file("Été.pdf", "application/pdf", vec![0, 1, 255]).unwrap(),
            b"Content-Type: image/png\r\nContent-ID: <i@x>\r\n\r\npng".to_vec(),
        ];
        for (body, markdown, format) in [
            ("Hi\n\nthere\n", false, "plain"),
            ("Hi **there**", true, "markdown"),
            ("2*3 is *six*\n\n", false, "plain"),
            ("", false, "either"),
        ] {
            let mut parts = files.to_vec();
            for _ in 0..3 {
                let raw = compose(&draft(body, markdown), &parts).unwrap();
                let read = reopen(&raw).unwrap();
                assert_eq!((read.body.as_str(), read.format), (body, format));
                let said: Vec<_> = read
                    .attachments
                    .iter()
                    .map(|one| (one.name.as_str(), one.mime.as_str(), one.size))
                    .collect();
                assert_eq!(
                    said,
                    [("Été.pdf", "application/pdf", 3), ("", "image/png", 3)]
                );
                parts = read.attachments.into_iter().map(|one| one.part).collect();
                assert_eq!(parts, files);
            }
        }
    }

    #[test]
    fn another_clients_files_open() {
        let text = "--b\r\nContent-Type: text/plain\r\n\r\nHi\r\n";
        let pdf = "--b\r\nContent-Type: application/pdf; name=\"a.pdf\"\r\n\r\nx\r\n";
        let notes = "--b\r\nContent-Type: text/plain\r\n\
                     Content-Disposition: attachment; filename=notes.txt\r\n\r\none\r\ntwo\r\n";
        for (parts, body, names) in [
            (vec![text, pdf, notes], "Hi", vec!["a.pdf", "notes.txt"]),
            (vec![text], "Hi", vec![]),
            (vec![pdf], "", vec!["a.pdf"]),
            (vec![notes, pdf], "", vec!["notes.txt", "a.pdf"]),
        ] {
            let raw = format!(
                "To: bob@example.com\r\nContent-Type: multipart/mixed; boundary=b\r\n\r\n\
                 This is a message in parts.\r\n{}--b--\r\n",
                parts.concat()
            );
            for raw in [raw.clone(), raw.replace("\r\n", "\n")] {
                let read = reopen(raw.as_bytes()).unwrap();
                assert_eq!(read.body, body);
                let read: Vec<_> = read.attachments.iter().map(|one| &one.name).collect();
                assert_eq!(read, names);
            }
        }
    }

    #[test]
    fn a_draft_with_no_type_is_text() {
        let read = reopen(b"To: Bob <bob@example.com>\r\n\r\nHi\r\n").unwrap();
        assert_eq!(
            (read.to.as_str(), read.body.as_str()),
            ("Bob <bob@example.com>", "Hi")
        );
    }

    #[test]
    fn unparsed_recipients_come_back_decoded_in_order() {
        for to in [
            "jösé@example.com",
            "jösé@example.com, bob@example.com",
            "ann@example.com, jösé@example.com, bob@example.com",
            "ann@example.com, jösé@example.com",
            "jösé@example.com, rémi@example.com, bob@example.com",
            "ann@example.com, jösé-very-long-local-part-past-forty-five-bytes@example.com, bob@example.com",
            "team:",
        ] {
            let mut written = draft("Hi", false);
            written.to = to.into();
            let read = again(&written).unwrap();
            assert_eq!(read.to, to, "round-trip for {to}");
        }
    }

    #[test]
    fn groups_open_flat_and_display_names_are_kept() {
        for (header, expected) in [
            (
                "To: team: a@example.com, b@example.com;\r\n",
                "a@example.com, b@example.com",
            ),
            (
                "To: team: a@example.com, b@example.com;, c@example.com\r\n",
                "a@example.com, b@example.com, c@example.com",
            ),
            (
                "To: \"Doe, Jane\" <jane@example.com>, Bob <bob@example.com>\r\n",
                "\"Doe, Jane\" <jane@example.com>, Bob <bob@example.com>",
            ),
            (
                "To: =?UTF-8?B?RG9lLCBKYW5l?= <jane@example.com>\r\n",
                "\"Doe, Jane\" <jane@example.com>",
            ),
            (
                "To: =?UTF-8?B?TMOpYQ==?= <lea@example.com>\r\n",
                "Léa <lea@example.com>",
            ),
            ("To: bob@example.com (Bob)\r\n", "Bob <bob@example.com>"),
            ("To:   \r\n", ""),
        ] {
            let raw = format!("{header}\r\nHi\r\n");
            let read = reopen(raw.as_bytes()).unwrap();
            assert_eq!(read.to, expected, "header: {header}");
        }
    }

    #[test]
    fn a_name_stays_beside_an_address_half_typed() {
        for to in ["Bob Lee <bob>", "\"Lee, Bob\" <bob@>"] {
            let mut unfinished = draft("Hi", false);
            unfinished.unfinished = true;
            unfinished.to = to.into();
            let read = reopen(&compose(&unfinished, &[]).unwrap()).unwrap();
            assert_eq!(read.to, to);
        }
    }

    #[test]
    fn a_sender_opens_as_an_address_alone() {
        let read = reopen(b"From: Ada <ada@example.org>\r\n\r\nHi\r\n").unwrap();
        assert_eq!(read.from, "ada@example.org");
    }
}
