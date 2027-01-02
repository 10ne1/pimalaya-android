//! # Files
//!
//! What a message carries beside the text a reader shows: the attachments
//! the store records, the files only its sender called inline, and the
//! pictures its HTML draws. All of them go along when it is forwarded.
//!
//! The store's list is pimdir's (STORAGE section 14.3), which leaves out a
//! part disposed `inline` and one named by a `Content-ID` alone. Mail clients
//! send documents so too, and a reader saying nothing of them would hide
//! them.

use std::{borrow::Cow, collections::HashSet, ptr};

use io_pimdir::summary::{
    file::PimdirFileSummary,
    mail::{attachments, first_occurrences},
};
use mime::tree::entity::MimeEntity;

use crate::{
    error::BridgeError,
    mail::{
        draft::{self, Attached},
        part,
        read::{Section, decoded, sections, shown, tree},
    },
};

/// The name of a message or a multipart that comes as a file with none.
const MESSAGE: &str = "message.eml";

/// One part that is a file, or a picture of the text.
pub struct Held<'t, 'a> {
    /// The part itself.
    pub part: &'t MimeEntity<'a>,
    /// Its IMAP section (RFC 3501 section 6.4.5).
    pub section: String,
    /// Whether the store records it as an attachment.
    pub listed: bool,
    /// The `Content-ID` the HTML draws it by, bare; [`None`] when it does not.
    pub cid: Option<String>,
}

/// The files of the message rooted at `root`, in document order, `listed`
/// the store's and `html` the HTML shown, empty for none.
pub fn held<'t, 'a>(
    root: &'t MimeEntity<'a>,
    listed: &[PimdirFileSummary],
    html: &str,
) -> Vec<Held<'t, 'a>> {
    let drawn = cids(html);
    let text = shown(root);
    sections(root)
        .into_iter()
        .filter_map(|section| {
            let part = section.part;
            let listed = listed
                .iter()
                .any(|file| file.part.as_ref() == Some(&section.number));
            let cid = content_id(part)
                .filter(|id| part.content_type().is_top("image") && drawn.contains(id));
            (listed || cid.is_some() || inline(&section, text)).then_some(Held {
                part,
                section: section.number,
                listed,
                cid,
            })
        })
        .collect()
}

/// Whether a part the store does not record is a file all the same: not the
/// text shown, nor another rendering of it, nor a signature's or an
/// encryption's own part (RFC 1847), nor more text with no name.
fn inline(section: &Section<'_, '_>, text: Option<&MimeEntity<'_>>) -> bool {
    let part = section.part;
    let media = part.content_type();
    let owned = section.parent.is_some_and(|(parent, index)| {
        let parent = parent.content_type();
        parent.is("multipart", "alternative")
            || parent.is("multipart", "encrypted")
            || parent.is("multipart", "signed") && index > 1
    });
    !owned
        && !media.is_top("multipart")
        && !text.is_some_and(|text| ptr::eq(text, part))
        && (part.attachment_name().is_some() || !media.is_top("text"))
}

/// A part's `Content-ID` with no angle brackets.
fn content_id(part: &MimeEntity<'_>) -> Option<String> {
    let field = part.header.get("Content-ID")?;
    let id = String::from_utf8_lossy(&field.unfolded()).into_owned();
    let id = id.trim().trim_start_matches('<').trim_end_matches('>');
    (!id.is_empty()).then(|| id.to_string())
}

/// The `Content-ID`s an HTML text names by `cid:` (RFC 2392), decoded.
fn cids(html: &str) -> HashSet<String> {
    let lower = html.to_ascii_lowercase();
    lower
        .match_indices("cid:")
        .filter(|(at, _)| !lower[..*at].ends_with(|last: char| last.is_ascii_alphanumeric()))
        .map(|(at, scheme)| {
            let rest = &html[at + scheme.len()..];
            let end = rest
                .find(|one: char| one.is_whitespace() || "\"'<>)".contains(one))
                .unwrap_or(rest.len());
            unescaped(&rest[..end].replace("&amp;", "&"))
        })
        .collect()
}

/// A URL's percent escapes undone.
fn unescaped(url: &str) -> String {
    let mut out = Vec::with_capacity(url.len());
    let mut rest = url.as_bytes();
    while let Some((first, after)) = rest.split_first() {
        let escaped = (*first == b'%')
            .then(|| after.get(..2))
            .flatten()
            .and_then(|hex| std::str::from_utf8(hex).ok())
            .and_then(|hex| u8::from_str_radix(hex, 16).ok());
        out.push(escaped.unwrap_or(*first));
        rest = if escaped.is_some() {
            &after[2..]
        } else {
            after
        };
    }
    String::from_utf8_lossy(&out).into_owned()
}

/// Hands each file of a message to `each`, one at a time, as the next
/// message takes it: every one [`held`] tells of.
///
/// An attachment goes as it stands when a draft holding it would open again;
/// one that would not, and a part that only its text drew or showed, goes as
/// an attachment of the bytes the reader opens. A multipart listed as one file
/// goes too, unless all it holds does.
pub fn forwarded(
    raw: &[u8],
    mut each: impl FnMut(Attached) -> Result<(), BridgeError>,
) -> Result<(), BridgeError> {
    if raw.is_empty() {
        return Err("Could not read the message".into());
    }
    let once = first_occurrences(raw);
    let cst = tree(&once, None);
    let root = &cst.root;
    let html = shown(root)
        .filter(|part| part.content_type().is("text", "html"))
        .and_then(MimeEntity::text)
        .unwrap_or_default();
    let files = held(root, &attachments::attachments(raw), &html);

    let all = sections(root);
    let whole = |file: &Held<'_, '_>| {
        let inside = format!("{}.", file.section);
        let mut leaves = all.iter().filter(|section| {
            section.number.starts_with(&inside) && section.part.body.multipart().is_none()
        });
        let held =
            |section: &Section<'_, '_>| files.iter().any(|one| one.section == section.number);
        leaves.clone().next().is_some() && leaves.all(held)
    };

    for file in &files {
        if file.part.body.multipart().is_some() && whole(file) {
            continue;
        }
        // NOTE: a message that is its one file has headers that are no part of
        // the file: who it went through, a blind copy.
        let carried = (file.listed && !ptr::eq(file.part, root))
            .then(|| draft::attachment(file.part))
            .flatten();
        each(match carried {
            Some(carried) => carried,
            None => as_file(file.part)?,
        })?;
    }
    Ok(())
}

/// A part as a plain attachment of the bytes it opens as.
fn as_file(held: &MimeEntity<'_>) -> Result<Attached, BridgeError> {
    let media = held.content_type();
    let mut said = part::said(held);
    if said.name.is_empty() {
        said.name = if media.is_top("message") || media.is_top("multipart") {
            MESSAGE.into()
        } else if media.is_top("image") {
            let sub = said.mime.split('/').nth(1).unwrap_or_default();
            format!("image.{}", sub.split('+').next().unwrap_or_default())
        } else {
            String::new()
        };
    }
    let charset = media
        .is_top("text")
        .then(|| media.param("charset"))
        .flatten();
    let content = decoded(held);
    let written = part::text_file(&said.name, &said.mime, charset, content.into_owned())?;
    let mime = match media.is_top("message") || media.is_top("multipart") {
        true => Cow::Borrowed("application/octet-stream"),
        false => Cow::Owned(said.mime),
    };
    Ok(Attached {
        name: said.name,
        mime: mime.into_owned(),
        size: said.size,
        path: String::new(),
        part: written,
    })
}

#[cfg(test)]
mod tests {
    use crate::mail::{
        compose::{Draft, compose},
        draft::reopen,
        files::*,
        part::content,
        read::{parse, write_part},
    };

    const PDF: &str = "Content-Type: application/pdf; name=\"a.pdf\"\r\n\
                       Content-Disposition: attachment; filename=\"a.pdf\"\r\n\
                       Content-Transfer-Encoding: base64\r\n\r\nAAEC";

    const TEXT: &str = "Content-Type: text/plain\r\n\r\nHi";

    /// A message of one multipart.
    fn message(kind: &str, parts: &[&str]) -> Vec<u8> {
        entity(
            "From: a@example.org\r\nReceived: by x\r\n",
            "b",
            kind,
            parts,
        )
        .into_bytes()
    }

    fn entity(headers: &str, boundary: &str, kind: &str, parts: &[&str]) -> String {
        let parts: String = parts
            .iter()
            .map(|part| format!("--{boundary}\r\n{part}\r\n"))
            .collect();
        format!(
            "{headers}Content-Type: multipart/{kind}; boundary={boundary}\r\n\r\n{parts}--{boundary}--"
        )
    }

    /// What a forward takes: name, type, bytes.
    fn taken(raw: &[u8]) -> Vec<(String, String, Vec<u8>)> {
        let mut files = Vec::new();
        forwarded(raw, |file| {
            files.push(file);
            Ok(())
        })
        .unwrap();

        // NOTE: what it is for: a draft of them opens again, each listed.
        let parts: Vec<Vec<u8>> = files.iter().map(|file| file.part.clone()).collect();
        let draft = Draft {
            from: "a@example.org".into(),
            from_name: String::new(),
            to: String::new(),
            cc: String::new(),
            bcc: String::new(),
            subject: "Fwd: x".into(),
            body: "Hi".into(),
            markdown: false,
            date: "Mon, 5 Jan 2026 09:00:00 +0000".into(),
            message_id: "<x@example.org>".into(),
            in_reply_to: String::new(),
            references: String::new(),
            unfinished: true,
            attachments: Vec::new(),
        };
        let composed = compose(&draft, &parts).unwrap();
        let again = reopen(&composed).unwrap().attachments;
        let said = |files: &[Attached]| -> Vec<_> {
            files
                .iter()
                .map(|file| (file.name.clone(), file.mime.clone(), file.size))
                .collect()
        };
        assert_eq!(said(&again), said(&files));
        let listed = parse(&composed).unwrap();
        assert_eq!(listed.attachments.len(), files.len(), "each has the mark");

        files
            .into_iter()
            .map(|file| {
                let bytes = content(&file.part);
                assert_eq!(bytes.len(), file.size);
                (file.name, file.mime, bytes)
            })
            .collect()
    }

    /// The names a reader lists: the store's, then those it does not record.
    fn listed(raw: &[u8]) -> (Vec<String>, Vec<String>) {
        let read = parse(raw).unwrap();
        let names = |files: Vec<crate::mail::MessageAttachment>| {
            files.into_iter().map(|file| file.name).collect()
        };
        (names(read.attachments), names(read.inline))
    }

    fn file(name: &str, mime: &str, bytes: &[u8]) -> (String, String, Vec<u8>) {
        (name.into(), mime.into(), bytes.into())
    }

    #[test]
    fn an_attachment_goes_as_it_stands() {
        let raw = message("mixed", &[TEXT, PDF]);
        assert_eq!(taken(&raw), [file("a.pdf", "application/pdf", &[0, 1, 2])]);
        let mut parts = Vec::new();
        forwarded(&raw, |file| {
            parts.push(file.part);
            Ok(())
        })
        .unwrap();
        assert_eq!(parts, [PDF.as_bytes()]);
        assert_eq!(taken(&message("mixed", &[TEXT])), []);
        assert!(forwarded(b"", |_| Ok(())).is_err());
    }

    /// As Apple Mail sends a document.
    #[test]
    fn a_file_sent_inline_is_listed_and_goes() {
        let inline = PDF.replace("attachment", "inline");
        let patch = "Content-Type: text/x-patch; charset=iso-8859-2; name=a.patch\r\n\
                     Content-Disposition: inline\r\nContent-Transfer-Encoding: 8bit\r\n\r\nx";
        let footer = "Content-Type: text/plain\r\n\r\nthe list's footer";
        let raw = message("mixed", &[TEXT, &inline, patch, footer]);
        assert_eq!(
            listed(&raw),
            (vec![], vec!["a.pdf".to_string(), "a.patch".to_string()])
        );
        assert!(!parse(&raw).unwrap().attachment_mark);
        assert_eq!(
            taken(&raw),
            [
                file("a.pdf", "application/pdf", &[0, 1, 2]),
                file("a.patch", "text/x-patch", b"x")
            ]
        );
        let mut charsets = 0;
        forwarded(&raw, |file| {
            let part = String::from_utf8(file.part).unwrap();
            charsets += part.matches("iso-8859-2").count();
            Ok(())
        })
        .unwrap();
        assert_eq!(charsets, 1, "its charset is kept");
    }

    #[test]
    fn a_picture_of_the_text_is_drawn_and_goes() {
        let html = "Content-Type: text/html\r\n\r\n<p><img src=\"cid:A%2Bb@x\"> \
                    <b style='background:url(CID:c&amp;d@x)'>acid:z@x</b>";
        let png = |id: &str| {
            format!(
                "Content-Type: image/png\r\nContent-ID: <{id}>\r\n\
                 Content-Disposition: inline\r\n\r\n{id}"
            )
        };
        let pictures = ["A+b@x", "c&d@x", "z@x"].map(png);
        let related = entity(
            "",
            "r",
            "related",
            &[html, &pictures[0], &pictures[1], &pictures[2]],
        );
        let raw = message("alternative", &[TEXT, &related]);
        let read = parse(&raw).unwrap();
        assert_eq!(read.kind, "html");
        let drawn: Vec<_> = read
            .pictures
            .iter()
            .map(|one| (one.cid.as_str(), one.mime.as_str(), one.part.as_str()))
            .collect();
        assert_eq!(
            drawn,
            [("A+b@x", "image/png", "2.2"), ("c&d@x", "image/png", "2.3")]
        );
        assert_eq!(read.inline.len(), 1, "one the text does not draw is listed");
        assert_eq!(read.inline[0].part, "2.4");
        assert_eq!(
            taken(&raw),
            [b"A+b@x", b"c&d@x".as_slice(), b"z@x"].map(|id| file("image.png", "image/png", id))
        );
    }

    /// Not read as the text, nor is a picture's bytes what the reader shows.
    #[test]
    fn a_picture_before_the_text_hides_none_of_it() {
        let png = "Content-Type: image/png; name=a.png\r\nContent-Disposition: inline\r\n\r\npng";
        for text in [TEXT, "Content-Type: text/html\r\n\r\nHi"] {
            let raw = message("mixed", &[png, text]);
            assert_eq!(parse(&raw).unwrap().body, "Hi");
            assert_eq!(listed(&raw).1, ["a.png"]);
        }
    }

    #[test]
    fn what_is_no_file_is_neither_listed_nor_taken() {
        let signed = entity(
            "",
            "s",
            "signed",
            &[
                TEXT,
                "Content-Type: application/pgp-signature; name=signature.asc\r\n\r\nsig",
            ],
        );
        let invitation = "Content-Type: text/calendar; name=invite.ics\r\n\r\nBEGIN:VCALENDAR";
        let both = entity("", "a", "alternative", &[TEXT, invitation]);
        let raw = message("mixed", &[&signed, &both]);
        assert_eq!(listed(&raw), (vec![], vec![]));
        assert_eq!(taken(&raw), []);
    }

    #[test]
    fn a_part_that_cannot_go_as_it_stands_goes_as_a_file() {
        let name = "Content-Type: text/csv; name=\"\u{e9}.csv\"\r\n\
                    Content-Disposition: attachment; filename=\"\u{e9}.csv\"\r\n\r\n1,2";
        let nested = "Content-Type: message/rfc822\r\n\r\nSubject: \u{e9}\r\n\r\nHi";
        let unnamed = "Content-Type: text/plain\r\nContent-Disposition: x-odd\r\n\r\nodd";
        let encoding = "Content-Type: a/b; name=u\r\n\
                        Content-Transfer-Encoding: x-uuencode\r\n\r\nh\u{e9}";
        let raw = message("mixed", &[TEXT, name, nested, unnamed, encoding]);
        assert_eq!(listed(&raw).0.len(), 4);
        assert_eq!(
            taken(&raw),
            [
                file("\u{e9}.csv", "text/csv", b"1,2"),
                file(
                    "message.eml",
                    "application/octet-stream",
                    "Subject: \u{e9}\r\n\r\nHi".as_bytes()
                ),
                file("", "text/plain", b"odd"),
                file("u", "a/b", "h\u{e9}".as_bytes()),
            ]
        );
    }

    #[test]
    fn a_message_that_is_its_file_gives_none_of_its_headers() {
        let raw = format!("Received: by secret\r\nBcc: eve@example.org\r\n{PDF}\r\n");
        assert_eq!(
            taken(raw.as_bytes()),
            [file("a.pdf", "application/pdf", &[0, 1, 2])]
        );
        forwarded(raw.as_bytes(), |file| {
            let part = String::from_utf8(file.part).unwrap();
            assert!(!part.contains("secret") && !part.contains("eve"), "{part}");
            Ok(())
        })
        .unwrap();
    }

    /// The reader opens it with what it holds, not empty.
    #[test]
    fn a_multipart_sent_as_a_file_loses_nothing() {
        let attached = "Content-Disposition: attachment\r\n";
        let files = entity(attached, "n", "mixed", &[PDF, PDF]);
        let raw = message("mixed", &[TEXT, &files]);
        assert_eq!(listed(&raw).0, ["", "a.pdf", "a.pdf"]);
        assert_eq!(taken(&raw).len(), 2, "its files alone");

        let text = entity(attached, "n", "mixed", &[TEXT, PDF]);
        let raw = message("mixed", &[TEXT, &text]);
        let taken = taken(&raw);
        assert_eq!(taken.len(), 2);
        assert_eq!(taken[0].0, "message.eml");
        assert_eq!(taken[0].2, text.as_bytes());
        let mut opened = Vec::new();
        write_part(&raw, "2", &mut opened).unwrap();
        assert_eq!(opened, text.as_bytes());
    }
}
