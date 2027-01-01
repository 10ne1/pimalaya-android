//! # CalDAV calendar management tests
//!
//! Each change sent through [`Calendars::manage`] over a scripted
//! transport: the requests a server sees, in order, what the bridge refuses
//! to send whatever the app asks, and what an answer naming a property
//! refused is taken for.
//!
//! [`Calendars::manage`]: crate::calendar::Calendars::manage

use io_webdav::rfc4791::calendar::CaldavCalendar as DavCalendar;
use serde_json::{Value, json};

use crate::{
    calendar::{
        caldav::{CalendarHome, manage::rights},
        manage::{
            CalendarChanged, CalendarRights,
            script::{done, http, send},
        },
    },
    client::script::Step,
    error::{BridgeError, REFUSED},
};

/// A context root: no well-known probe before it.
const BASE: &str = "https://dav.example.org/dav/";

const HOME: &str = "/dav/calendars/jane/";

const FAMILY: &str = "https://dav.example.org/dav/calendars/jane/family/";

/// What the walk to the home set sends.
const WALK: [&str; 2] = ["PROPFIND /dav/", "PROPFIND /dav/principals/jane/"];

const JANE: &str = "<D:owner><D:href>/dav/principals/jane/</D:href></D:owner>";

const ALL: &str = "<D:current-user-privilege-set><D:privilege><D:all/></D:privilege>\
    </D:current-user-privilege-set>";

/// A 207 holding `rows`.
fn multistatus(rows: &str) -> Step {
    let xml = format!(
        "<D:multistatus xmlns:D=\"DAV:\" xmlns:C=\"urn:ietf:params:xml:ns:caldav\" \
         xmlns:CS=\"http://calendarserver.org/ns/\" xmlns:A=\"http://apple.com/ns/ical/\">\
         {rows}</D:multistatus>"
    );
    http(207, &xml)
}

/// A row of a 207 naming `href`, `props` answered with `status`.
fn row(href: &str, props: &str, status: u16) -> String {
    format!(
        "<D:response><D:href>{href}</D:href><D:propstat><D:prop>{props}</D:prop>\
         <D:status>HTTP/1.1 {status} Said</D:status></D:propstat></D:response>"
    )
}

/// The answers of the walk from the context root to the home set.
fn walk() -> [Step; 2] {
    let principal = "<D:current-user-principal><D:href>/dav/principals/jane/</D:href>\
        </D:current-user-principal>";
    let home = format!("<C:calendar-home-set><D:href>{HOME}</D:href></C:calendar-home-set>");
    [
        multistatus(&row("/dav/", principal, 200)),
        multistatus(&row("/dav/principals/jane/", &home, 200)),
    ]
}

/// The walk, then the home set holding the family calendar with `props`.
fn family(types: &str, props: &str) -> Vec<Step> {
    let props = format!(
        "<D:resourcetype><D:collection/><C:calendar/>{types}</D:resourcetype>\
         <D:displayname>Family</D:displayname>{props}"
    );
    let href = format!("{HOME}family/");
    let listed = multistatus(&row(&href, &props, 200));
    walk().into_iter().chain([listed]).collect()
}

fn caldav(
    change: Value,
    steps: impl IntoIterator<Item = Step>,
) -> (Result<CalendarChanged, BridgeError>, Vec<String>) {
    send(BASE, change, steps)
}

fn create(tasks: bool) -> Value {
    json!({ "op": "create", "name": "Family", "tasks": tasks })
}

fn rename() -> Value {
    json!({ "op": "rename", "url": FAMILY, "name": "Kin" })
}

fn delete() -> Value {
    json!({ "op": "delete", "url": FAMILY })
}

/// The methods of the requests `sent`, their bodies left out.
fn methods(sent: &[String]) -> Vec<&str> {
    let requests = sent.iter().filter(|line| !line.starts_with("<?xml"));
    requests.map(|line| line.as_str()).collect()
}

/// Asserts that a deletion is refused for good, `steps` its reads alone,
/// and `why` told.
fn refused(why: &str, steps: impl IntoIterator<Item = Step>) {
    let (answered, sent) = caldav(delete(), steps);
    let err = answered.err().unwrap();

    assert_eq!(err.status, Some(REFUSED));
    assert!(err.refused);
    assert!(err.message.contains(why), "{}", err.message);
    let reads = methods(&sent);
    assert!(
        reads.iter().all(|line| line.starts_with("PROPFIND ")),
        "{reads:?}"
    );
}

/// A calendar is created under a name of its own, holding the one kind it
/// was asked for, and answers where its items go.
#[test]
fn a_calendar_is_created_with_its_type() {
    let mut paths = Vec::new();
    for (tasks, component) in [(false, "VEVENT"), (true, "VTODO")] {
        let steps = walk().into_iter().chain([http(201, "")]);
        let (answered, sent) = caldav(create(tasks), steps);
        let calendar = answered.unwrap().calendar.unwrap();

        let methods = methods(&sent);
        assert_eq!(methods[..2], WALK);
        assert_eq!(methods.len(), 3);
        let path = methods[2].strip_prefix("MKCALENDAR ").unwrap();
        assert_eq!(calendar.url, format!("https://dav.example.org{path}"));
        assert_eq!(calendar.vevent, Some(!tasks));
        assert_eq!(calendar.vtodo, Some(tasks));

        let name = path.strip_prefix(HOME).unwrap();
        assert_eq!(name.len(), "00000000-0000-4000-8000-000000000000/".len());
        let body = sent.last().unwrap();
        assert!(body.contains("<D:displayname>Family</D:displayname>"));
        assert!(body.contains(&format!(
            "<C:supported-calendar-component-set><C:comp name=\"{component}\"/>\
             </C:supported-calendar-component-set>"
        )));
        paths.push(path.to_string());
    }
    assert_ne!(paths[0], paths[1]);
}

/// A server that takes no new calendar, or not with these properties, said
/// so: neither is an answer lost.
#[test]
fn a_creation_refused_is_no_lost_answer() {
    let steps = walk().into_iter().chain([http(403, "")]);
    let (answered, _) = caldav(create(false), steps);
    assert_eq!(answered.err().unwrap().status, Some(403));

    let set = row(HOME, "<C:supported-calendar-component-set/>", 403);
    let steps = walk().into_iter().chain([multistatus(&set)]);
    let (answered, _) = caldav(create(true), steps);
    let err = answered.err().unwrap();
    assert_eq!(err.status, Some(REFUSED));
    assert!(
        err.message.contains("supported-calendar-component-set"),
        "{}",
        err.message
    );
}

/// A name and a color go each in a request of its own, neither clearing
/// what it does not name.
#[test]
fn a_name_and_a_color_are_each_patched_alone() {
    let named = row(FAMILY, "<D:displayname/>", 200);
    let (answered, sent) = caldav(rename(), [multistatus(&named)]);
    answered.unwrap();
    assert_eq!(methods(&sent), ["PROPPATCH /dav/calendars/jane/family/"]);
    assert!(sent[1].contains("<D:prop><D:displayname>Kin</D:displayname></D:prop>"));
    assert!(!sent[1].contains("calendar-color") && !sent[1].contains("<D:remove>"));

    let recolor = json!({ "op": "recolor", "url": FAMILY, "color": "#2A6FDB" });
    let colored = row(FAMILY, "<A:calendar-color/>", 200);
    let (answered, sent) = caldav(recolor, [multistatus(&colored)]);
    answered.unwrap();
    assert_eq!(methods(&sent), ["PROPPATCH /dav/calendars/jane/family/"]);
    assert!(sent[1].contains(">#2A6FDB</A:calendar-color></D:prop>"));
    assert!(!sent[1].contains("displayname"));
}

/// A `PROPPATCH` answers 207 whatever it decided: a property refused is a
/// refusal, one never named is as unsure as an answer lost, and a calendar
/// the row answers 404 for is gone.
#[test]
fn a_property_not_changed_is_never_taken_for_changed() {
    let gone = format!(
        "<D:response><D:href>{FAMILY}</D:href><D:status>HTTP/1.1 404 Not Found</D:status>\
         </D:response>"
    );
    let answers = [
        (row(FAMILY, "<D:displayname/>", 403), Some(REFUSED)),
        (row(FAMILY, "<D:displayname/>", 507), Some(REFUSED)),
        (row(FAMILY, "", 200), None),
        (row(FAMILY, "<A:calendar-color/>", 200), None),
        (gone, Some(404)),
    ];
    for (rows, status) in answers {
        let (answered, sent) = caldav(rename(), [multistatus(&rows)]);
        let err = answered.err().unwrap_or_else(|| panic!("{rows}"));
        assert_eq!(err.status, status, "{rows}");
        assert_eq!(methods(&sent).len(), 1);
    }
}

/// A calendar whose server says it is the user's is read again, then
/// deleted.
#[test]
fn a_calendar_of_the_users_is_deleted() {
    for props in [format!("{JANE}{ALL}"), JANE.into()] {
        let steps = family("", &props).into_iter().chain([done()]);
        let (answered, sent) = caldav(delete(), steps);
        answered.unwrap();
        let expected = [
            WALK[0],
            WALK[1],
            "PROPFIND /dav/calendars/jane/",
            "DELETE /dav/calendars/jane/family/",
        ];
        assert_eq!(methods(&sent), expected);
    }
}

/// Nothing but the user's own calendar, which its server lets them delete,
/// is ever deleted, whatever the app offered.
#[test]
fn a_calendar_not_the_users_to_delete_is_refused() {
    let bruno = "<D:owner><D:href>/dav/principals/bruno/</D:href></D:owner>";
    let read = "<D:current-user-privilege-set><D:privilege><D:read/></D:privilege>\
        <D:privilege><D:write-properties/></D:privilege></D:current-user-privilege-set>";
    let theirs = "someone else's";
    refused(theirs, family("", &format!("{bruno}{ALL}")));
    refused(theirs, family("<CS:shared/>", &format!("{JANE}{ALL}")));
    let unsaid = "does not say";
    refused(unsaid, family("", ALL));
    refused(unsaid, family("", &format!("<D:owner/>{ALL}")));
    refused(unsaid, family("", &format!("{JANE}{read}")));
    let nothing = "<D:current-user-privilege-set/>";
    refused(unsaid, family("", &format!("{JANE}{nothing}")));
}

/// A calendar gone since the page opened is told as gone, nothing sent.
#[test]
fn a_calendar_gone_is_not_deleted() {
    let steps = walk().into_iter().chain([multistatus("")]);
    let (answered, sent) = caldav(delete(), steps);

    assert_eq!(answered.err().unwrap().status, Some(404));
    assert!(!sent.iter().any(|line| line.starts_with("DELETE ")));
}

/// The calendar invitations go to is its server's to keep (RFC 6638 section
/// 4.3): the refusal says so, no request spent on asking first.
#[test]
fn the_default_calendar_is_refused_by_its_server() {
    let body = "<D:error xmlns:D=\"DAV:\" xmlns:C=\"urn:ietf:params:xml:ns:caldav\">\
        <C:default-calendar-needed/></D:error>";
    let steps = family("", JANE).into_iter().chain([http(403, body)]);
    let err = caldav(delete(), steps).0.err().unwrap();
    assert_eq!(err.status, Some(REFUSED));
    assert!(err.message.contains("invitations"), "{}", err.message);

    let steps = family("", JANE).into_iter().chain([http(403, "")]);
    let err = caldav(delete(), steps).0.err().unwrap();
    assert_eq!(err.status, Some(403));
}

/// CalDAV lists no people, and nothing says what taking a calendar off the
/// list leaves its owner.
#[test]
fn what_caldav_has_no_request_for_is_never_sent() {
    for change in [
        json!({ "op": "unlist", "url": FAMILY }),
        json!({ "op": "people", "url": FAMILY }),
        json!({ "op": "share", "url": FAMILY, "address": "ana@example.net", "role": "reader" }),
        json!({ "op": "unshare", "url": FAMILY, "person": "ana" }),
    ] {
        let (answered, sent) = caldav(change, []);
        assert_eq!(answered.err().unwrap().status, Some(501));
        assert!(sent.is_empty(), "{sent:?}");
    }
}

/// A change whose answer is lost is sent once, and its failure names no
/// status: nothing says whether it landed.
#[test]
fn a_lost_answer_sends_nothing_again() {
    let recolor = json!({ "op": "recolor", "url": FAMILY, "color": "#2A6FDB" });
    let changes = [
        (create(true), walk().into_iter().collect()),
        (rename(), Vec::new()),
        (recolor, Vec::new()),
        (delete(), family("", JANE)),
    ];
    for (change, reads) in changes {
        let steps = reads.into_iter().chain([Step::Fail]);
        let (answered, sent) = caldav(change, steps);
        assert_eq!(answered.err().unwrap().status, None);
        let writes = methods(&sent);
        let writes = writes.iter().filter(|line| !line.starts_with("PROPFIND "));
        assert_eq!(writes.count(), 1, "{sent:?}");
    }
}

/// What the page offers, read off the listing.
#[test]
fn the_rights_follow_whose_the_calendar_is() {
    let home = CalendarHome {
        principal: Some("https://dav.example.org/p/jane%40x/".parse().unwrap()),
        url: "https://p42.example.org/c/jane/".parse().unwrap(),
    };
    let of = |home: &CalendarHome, owner: Option<&str>, held: Option<&[&str]>, types: &[&str]| {
        rights(
            home,
            &DavCalendar {
                owner: owner.map(Into::into),
                privileges: held.map(|held| held.iter().map(ToString::to_string).collect()),
                types: types.iter().map(ToString::to_string).collect(),
                ..Default::default()
            },
        )
    };
    let whole = CalendarRights {
        owned: true,
        rename: true,
        recolor: true,
        delete: true,
        ..Default::default()
    };
    let nobodys = CalendarRights {
        delete: false,
        ..whole.clone()
    };
    let fixed = CalendarRights {
        owned: true,
        ..Default::default()
    };
    let others = CalendarRights::default();

    let jane = Some("/p/jane@x");
    for owner in [
        "/p/jane@x",
        "/p/jane%40x/",
        "https://dav.example.org/p/jane%40x/",
        "https://p42.example.org/p/jane%40x",
    ] {
        assert_eq!(of(&home, Some(owner), None, &[]), whole, "{owner}");
    }
    for owner in [
        "/p/bruno/",
        "/p/jane%40x/calendar-proxy-write/",
        "https://elsewhere.example.net/p/jane%40x/",
        "//",
    ] {
        assert_eq!(of(&home, Some(owner), None, &[]), others, "{owner}");
    }
    assert_eq!(of(&home, jane, None, &["calendar", "shared"]), others);
    assert_eq!(of(&home, None, None, &["calendar", "shared"]), others);
    assert_eq!(of(&home, jane, None, &["calendar", "shared-owner"]), whole);

    assert_eq!(of(&home, None, None, &[]), nobodys);
    assert_eq!(of(&home, Some(""), Some(&["all"]), &[]), nobodys);

    for held in [&["all"][..], &["write"]] {
        assert_eq!(of(&home, jane, Some(held), &[]), whole, "{held:?}");
    }
    assert_eq!(
        of(&home, jane, Some(&["read", "write-properties"]), &[]),
        nobodys
    );
    assert_eq!(of(&home, jane, Some(&["read"]), &[]), fixed);
    assert_eq!(of(&home, jane, Some(&[]), &[]), fixed);

    let unnamed = CalendarHome {
        principal: None,
        url: home.url.clone(),
    };
    assert_eq!(of(&unnamed, jane, None, &[]), nobodys);
    assert_eq!(of(&unnamed, jane, None, &["calendar", "shared"]), others);
}
