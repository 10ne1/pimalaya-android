//! # Parts
//!
//! An attachment of a message being written, as the complete MIME part the
//! message takes: its header block and its encoded body.
//!
//! A file picked on the phone is made one once ([`file`]); a part of a draft
//! is cut out of it as it stands ([`carried`]), so what its writer said of it
//! (a charset, a `Content-ID`) outlives any number of saves. Either is 7-bit
//! with CRLF line ends, which every server takes, and ends with no line
//! break: that one is the next delimiter's (RFC 2046 section 5.1.1).

use std::borrow::Cow;

use mime::{
    build::MimeBuildOptions,
    header::{MimeHeader, MimeHeaderKind, MimeHeaderName},
    mime::{Mime, MimeBody},
    tree::{cst::MimeCst, entity::MimeEntity},
    value::{
        MimeHeaderValue,
        content_type::{MimeContentType, MimeDisposition, MimeParam},
        transfer_encoding::MimeTransferEncoding,
    },
};

use crate::{error::BridgeError, mail::base64};

/// The longest line a message may hold, its CRLF aside (RFC 5322 section
/// 2.1.1).
const MAX_OCTETS: usize = 998;

/// How many bytes one base64 line carries, 76 characters (RFC 2045 section
/// 6.8).
const LINE_BYTES: usize = 57;

/// What a part with no better type is.
const BYTES: (&str, &str) = ("application", "octet-stream");

/// One file as an attached part, its bytes unchanged whatever they are.
///
/// Always in base64. A message or a multipart takes no encoding (RFC 2046
/// section 5.2.1, RFC 2045 section 6.4), so a file of such a type goes as
/// plain bytes, its name telling what it is.
pub fn file(name: &str, media_type: &str, content: Vec<u8>) -> Result<Vec<u8>, BridgeError> {
    text_file(name, media_type, None, content)
}

/// [`file`], of a text whose `charset` is known.
pub fn text_file(
    name: &str,
    media_type: &str,
    charset: Option<String>,
    content: Vec<u8>,
) -> Result<Vec<u8>, BridgeError> {
    let (top, sub) = media_type
        .split_once('/')
        .filter(|(top, sub)| token(top) && token(sub))
        .filter(|(top, _)| {
            !["message", "multipart"]
                .iter()
                .any(|kind| top.eq_ignore_ascii_case(kind))
        })
        .unwrap_or(BYTES);
    let mut params = Vec::new();
    if !name.is_empty() {
        params.push(MimeParam {
            name: "filename".into(),
            value: name.into(),
        });
    }

    let known = |kind, value| MimeHeader {
        name: MimeHeaderName::Known(kind),
        value,
    };
    let part = Mime {
        headers: vec![
            known(
                MimeHeaderKind::ContentType,
                MimeHeaderValue::ContentType(MimeContentType {
                    top: top.into(),
                    sub: sub.into(),
                    params: charset
                        .into_iter()
                        .map(|value| MimeParam {
                            name: "charset".into(),
                            value,
                        })
                        .collect(),
                }),
            ),
            known(
                MimeHeaderKind::ContentDisposition,
                MimeHeaderValue::Disposition(MimeDisposition {
                    kind: "attachment".into(),
                    params,
                }),
            ),
            known(
                MimeHeaderKind::ContentTransferEncoding,
                MimeHeaderValue::TransferEncoding(MimeTransferEncoding::Base64),
            ),
        ],
        body: MimeBody::Binary(content),
    };
    let opts = MimeBuildOptions {
        legacy_name: true,
        ..Default::default()
    };
    let mut bytes = part
        .to_bytes(&opts)
        .map_err(|err| BridgeError::from(err.to_string()))?;
    while bytes.ends_with(b"\r\n") && !bytes.ends_with(b"\r\n\r\n") {
        bytes.truncate(bytes.len() - 2);
    }
    Ok(bytes)
}

/// Whether a text is one RFC 2045 token.
fn token(text: &str) -> bool {
    !text.is_empty()
        && text
            .bytes()
            .all(|byte| byte.is_ascii_graphic() && !b"()<>@,;:\\\"/[]?=".contains(&byte))
}

/// Whether a part is a file beside the text rather than more of the message:
/// disposed as an attachment, or named, or no text.
pub fn attached(part: &MimeEntity<'_>) -> bool {
    part.attachment_name().is_some()
        || part
            .disposition()
            .is_some_and(|disposition| disposition.is("attachment"))
        || !part.content_type().is_top("text")
}

/// One part of a draft as the next version carries it, [`None`] for one that
/// cannot be without a change its writer would see.
///
/// As it stands when it is 7-bit already. Else a single part is encoded again
/// in base64, every header but that encoding kept; a nested message, or a
/// report of that type, which takes no encoding, only has its line ends made
/// CRLF.
pub fn carried(part: &MimeEntity<'_>) -> Option<Vec<u8>> {
    let raw = part.to_bytes();
    if clean(&raw) {
        return Some(raw);
    }
    if part.body.leaf().is_none() || part.content_type().is_top("message") {
        let raw = crlf(&raw).into_owned();
        return clean(&raw).then_some(raw);
    }

    let (content, problems) = part.decoded_checked()?;
    if problems.malformed_encoding || problems.unknown_encoding {
        return None;
    }
    let mut out = Vec::with_capacity(raw.len() * 3 / 2);
    for field in part.header.fields() {
        if !field.is("Content-Transfer-Encoding") {
            out.extend_from_slice(&crlf(field.line()));
            if !out.ends_with(b"\r\n") {
                out.extend_from_slice(b"\r\n");
            }
        }
    }
    if !clean(&out) {
        return None;
    }
    out.extend_from_slice(b"Content-Transfer-Encoding: base64\r\n\r\n");
    out.extend_from_slice(lines(&content).as_bytes());
    Some(out)
}

/// Base64 in lines of 76, the last with no line break.
fn lines(content: &[u8]) -> String {
    let mut out = String::with_capacity(content.len() * 3 / 2);
    for line in content.chunks(LINE_BYTES) {
        if !out.is_empty() {
            out.push_str("\r\n");
        }
        out.push_str(&base64(line));
    }
    out
}

/// Every line end as CRLF.
fn crlf(raw: &[u8]) -> Cow<'_, [u8]> {
    let bare = raw
        .iter()
        .enumerate()
        .any(|(at, byte)| *byte == b'\n' && (at == 0 || raw[at - 1] != b'\r'));
    if !bare {
        return Cow::Borrowed(raw);
    }
    let mut out = Vec::with_capacity(raw.len() + raw.len() / 32);
    let mut before = 0;
    for byte in raw {
        if *byte == b'\n' && before != b'\r' {
            out.push(b'\r');
        }
        out.push(*byte);
        before = *byte;
    }
    Cow::Owned(out)
}

/// Whether bytes are 7-bit as RFC 2045 section 2.7 has it: US-ASCII with no
/// NUL, CR and LF as line ends alone, no line over [`MAX_OCTETS`].
fn clean(raw: &[u8]) -> bool {
    let mut width = 0;
    let mut before = 0;
    for byte in raw {
        let fits = match byte {
            b'\n' => before == b'\r',
            0 | 0x80.. => false,
            _ => before != b'\r',
        };
        if !fits {
            return false;
        }
        width = match byte {
            b'\n' => 0,
            b'\r' => width,
            _ => width + 1,
        };
        if width > MAX_OCTETS {
            return false;
        }
        before = *byte;
    }
    before != b'\r'
}

/// The content of a part [`file`] or [`carried`] wrote, as it is saved or
/// opened: the transfer encoding undone, no charset converted.
pub fn content(part: &[u8]) -> Vec<u8> {
    let cst = MimeCst::parse(part);
    super::read::decoded(&cst.root).into_owned()
}

/// What the composer says of one part: its name, its type, its decoded size.
pub struct Said {
    /// The file name, empty when the part names none.
    pub name: String,
    /// The media type, lowercased; empty when unstated.
    pub mime: String,
    /// The decoded size in octets.
    pub size: usize,
}

/// Reads what the composer says of one part.
pub fn said(part: &MimeEntity<'_>) -> Said {
    let mime = match part.header.get("Content-Type") {
        Some(_) => {
            let media = part.content_type();
            let [top, sub] = [media.top, media.sub].map(String::from_utf8_lossy);
            format!("{top}/{sub}").to_ascii_lowercase()
        }
        None => String::new(),
    };
    Said {
        name: part.attachment_name().unwrap_or_default(),
        mime,
        size: super::read::decoded(part).len(),
    }
}

#[cfg(test)]
mod tests {
    use crate::mail::part::*;

    fn read(part: &[u8]) -> (String, String, Vec<u8>) {
        let cst = MimeCst::parse(part);
        let said = said(&cst.root);
        assert_eq!(said.size, content(part).len());
        (said.name, said.mime, content(part))
    }

    #[test]
    fn a_file_comes_back_byte_for_byte_under_its_name() {
        let every: Vec<u8> = (0..=255).cycle().take(70_000).collect();
        let texts: &[&[u8]] = &[
            b"",
            b"a",
            b"one\ntwo\r\nthree\rfour",
            b"\r\n",
            b"\n\n",
            b"--=_pimalaya_mixed_0\r\n",
            b"\xef\xbb\xbfid;name\n",
            &every,
        ];
        let long = format!("{}.pdf", "é".repeat(98));
        for name in [
            "a.pdf",
            "Facture n° 12 – été.pdf",
            "a \"quoted\"; name=b.txt",
            "=?UTF-8?B?eA==?=.txt",
            "発注書.xlsx",
            &long,
            "",
        ] {
            for bytes in texts {
                let part = file(name, "text/csv", bytes.to_vec()).unwrap();
                assert!(clean(&part), "{name}");
                assert!(part.ends_with(b"\r\n\r\n") || !part.ends_with(b"\n"));
                let (said, mime, content) = read(&part);
                assert_eq!((said.as_str(), mime.as_str()), (name, "text/csv"));
                assert_eq!(content, *bytes, "{name}");
            }
        }
    }

    #[test]
    fn a_type_that_takes_no_encoding_or_is_none_goes_as_bytes() {
        for media_type in [
            "message/rfc822",
            "Multipart/mixed",
            "",
            "pdf",
            "a/b c",
            "a/b\r\nX: y",
        ] {
            let part = file("a.eml", media_type, b"Subject: x\n\ny\n".to_vec()).unwrap();
            let (name, mime, content) = read(&part);
            assert_eq!(name, "a.eml");
            assert_eq!(mime, "application/octet-stream", "{media_type:?}");
            assert_eq!(content, b"Subject: x\n\ny\n");
        }
    }

    #[test]
    fn a_clean_part_is_carried_as_it_stands() {
        for raw in [
            "Content-Type: text/plain; charset=iso-8859-2; name=\"a.txt\"\r\n\
             Content-ID: <x@y>\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\n=E3=\r\n!",
            "Content-Type: message/rfc822\r\n\r\nSubject: x\r\n\r\nHi\r\n",
        ] {
            let cst = MimeCst::parse(raw.as_bytes());
            assert_eq!(carried(&cst.root).as_deref(), Some(raw.as_bytes()));
        }
    }

    #[test]
    fn a_part_not_7_bit_is_encoded_with_its_bytes_and_headers_kept() {
        let long = "x".repeat(2_000);
        for (encoding, body, bytes) in [
            ("8bit", "d\u{e9}j\u{e0}\r\n", "d\u{e9}j\u{e0}\r\n"),
            ("7bit", "one\ntwo\n", "one\ntwo\n"),
            ("binary", "a\0b\rc", "a\0b\rc"),
            ("7bit", &long, &long),
        ] {
            let raw = format!(
                "Content-Type: text/plain; charset=utf-8; name=a.txt\r\n\
                 Content-Transfer-Encoding: {encoding}\r\nContent-ID: <x@y>\r\n\r\n{body}"
            );
            let cst = MimeCst::parse(raw.as_bytes());
            let part = carried(&cst.root).unwrap();
            assert!(clean(&part), "{encoding}");
            let text = String::from_utf8(part.clone()).unwrap();
            assert!(text.contains("charset=utf-8") && text.contains("Content-ID: <x@y>\r\n"));
            assert_eq!(text.matches("Content-Transfer-Encoding").count(), 1);
            assert_eq!(read(&part).2, bytes.as_bytes(), "{encoding}");
        }
    }

    /// As a draft kept with LF line ends, a maildir's, hands its parts over.
    #[test]
    fn a_part_with_bare_line_feeds_keeps_its_bytes() {
        let raw = b"Content-Type: application/pdf; name=a.pdf\n\
                    Content-Transfer-Encoding: base64\n\nAAEC\nAwQ=\n";
        let cst = MimeCst::parse(raw);
        let part = carried(&cst.root).unwrap();
        assert!(clean(&part));
        assert_eq!(read(&part).2, [0, 1, 2, 3, 4]);

        let raw = b"Content-Type: message/rfc822\n\nSubject: x\n\nHi\n";
        let cst = MimeCst::parse(raw);
        assert!(clean(&carried(&cst.root).unwrap()));
    }

    #[test]
    fn a_part_that_would_change_is_not_carried() {
        for raw in [
            "Content-Type: message/rfc822\r\n\r\nSubject: \u{e9}\r\n\r\nHi\r\n",
            "Content-Type: text/plain; name=\"\u{e9}\"\r\n\r\nHi",
            "Content-Type: a/b\r\nContent-Transfer-Encoding: x-uuencode\r\n\r\nh\u{e9}",
            "Content-Type: a/b\r\nContent-Transfer-Encoding: base64\r\n\r\nAA\u{e9}!AA",
        ] {
            let cst = MimeCst::parse(raw.as_bytes());
            assert_eq!(carried(&cst.root), None, "{raw}");
        }
    }

    /// RFC 2046 section 5.2 lets no `message/*` be encoded, a delivery status
    /// included, which the parser takes as a leaf.
    #[test]
    fn a_report_is_never_encoded() {
        let carry = |raw: &[u8]| carried(&MimeCst::parse(raw).root);
        let report = b"Content-Type: message/delivery-status\n\nReporting-MTA: dns; x\n";
        assert_eq!(
            carry(report).unwrap(),
            b"Content-Type: message/delivery-status\r\n\r\nReporting-MTA: dns; x\r\n"
        );
        assert!(carry("Content-Type: message/delivery-status\r\n\r\né".as_bytes()).is_none());
    }
}
