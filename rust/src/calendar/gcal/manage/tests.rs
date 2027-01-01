//! # Google calendar management tests
//!
//! Each change sent through [`Calendars::manage`] over a scripted
//! transport: the requests Google sees, in order, and what the bridge
//! refuses to send whatever the app asks.

use serde_json::{Value, from_str, from_value, json};

use crate::{
    account::AccountJson,
    calendar::{
        Calendars,
        gcal::gcal_calendar,
        manage::{CalendarChange, CalendarChanged, CalendarRights},
    },
    client::{
        Client,
        script::{Script, Step, answer},
    },
    error::{BridgeError, REFUSED},
};

const JANE: &str = "jane@example.com";

const BRUNO: &str = "bruno@example.com";

const FAMILY: &str = "family@group.calendar.google.com";

/// An HTTP answer of `status` carrying `body`.
fn http(status: u16, body: &str) -> Step {
    answer(&format!(
        "HTTP/1.1 {status} Said\r\ncontent-type: application/json\r\n\
         content-length: {}\r\n\r\n{body}",
        body.len()
    ))
}

fn ok(body: Value) -> Step {
    http(200, &body.to_string())
}

fn done() -> Step {
    answer("HTTP/1.1 204 No Content\r\n\r\n")
}

/// The entry of a calendar on Jane's list, owned by `owner`.
fn entry(owner: &str, role: &str) -> Step {
    ok(json!({ "id": FAMILY, "summary": "Family", "dataOwner": owner, "accessRole": role }))
}

/// Jane's own address, read off her primary calendar.
fn jane() -> Step {
    ok(json!({ "id": JANE, "primary": true, "accessRole": "owner" }))
}

/// Sends `change` to `base` over `steps`: what it answered, and the requests
/// sent, a method with its path then the body where there is one.
fn send(
    base: &str,
    change: Value,
    steps: impl IntoIterator<Item = Step>,
) -> (Result<CalendarChanged, BridgeError>, Vec<String>) {
    let change: CalendarChange = from_value(change).unwrap();
    let account = json!({ "baseUrl": base, "login": "", "secret": "token" });
    let account: AccountJson = from_str(&account.to_string()).unwrap();
    let account = account.account();
    let script = Script::new("");
    script.then(steps);

    let mut client = Client::new(script.clone());
    let answered = Calendars {
        client: &mut client,
        account: &account,
    }
    .manage(&change);

    let lines = script.seen().into_iter().filter_map(|line| {
        let request = line.strip_suffix(" HTTP/1.1");
        let request = request.map(|line| line.replace("/calendar/v3", "").replace("%40", "@"));
        request.or_else(|| line.starts_with('{').then_some(line))
    });
    (answered, lines.collect())
}

fn google(
    change: Value,
    steps: impl IntoIterator<Item = Step>,
) -> (Result<CalendarChanged, BridgeError>, Vec<String>) {
    send("google://jane@example.com", change, steps)
}

fn url() -> String {
    format!("google://jane@example.com/{FAMILY}")
}

fn get(calendar: &str) -> String {
    format!("GET /users/me/calendarList/{calendar}")
}

/// Asserts that `change` is refused for good, `steps` its reads alone.
fn refused(change: Value, steps: impl IntoIterator<Item = Step>) {
    let (answered, sent) = google(change, steps);
    let err = answered.err().unwrap();

    assert_eq!(err.status, Some(REFUSED));
    assert!(err.refused);
    assert!(sent.iter().all(|line| line.starts_with("GET ")), "{sent:?}");
}

/// The rights of a listed calendar, Jane's address known.
fn rights(entry: Value) -> CalendarRights {
    let calendar = gcal_calendar(from_value(entry).unwrap(), Some(JANE)).unwrap();
    calendar.rights.unwrap()
}

/// A created calendar answers where its events go.
#[test]
fn a_calendar_is_created_by_its_name() {
    let (answered, sent) = google(
        json!({ "op": "create", "name": "Family" }),
        [ok(
            json!({ "id": FAMILY, "summary": "Family", "dataOwner": JANE }),
        )],
    );
    let calendar = answered.unwrap().calendar.unwrap();

    assert_eq!(sent, ["POST /calendars", r#"{"summary":"Family"}"#]);
    assert_eq!(calendar.url, url());
    assert_eq!(calendar.color, None);
    assert!(calendar.rights.unwrap().delete);
}

/// The user's own calendar is renamed for everyone, someone else's for the
/// user alone.
#[test]
fn a_rename_goes_where_the_name_is_the_users() {
    let change = json!({ "op": "rename", "url": url(), "name": "Home" });
    let (answered, sent) = google(
        change.clone(),
        [entry(JANE, "owner"), jane(), ok(json!({ "id": FAMILY }))],
    );
    answered.unwrap();
    assert_eq!(
        sent,
        [
            get(FAMILY),
            get("primary"),
            format!("PATCH /calendars/{FAMILY}"),
            r#"{"summary":"Home"}"#.into(),
        ]
    );

    for role in ["reader", "owner"] {
        let (answered, sent) = google(
            change.clone(),
            [entry(BRUNO, role), jane(), ok(json!({ "id": FAMILY }))],
        );
        answered.unwrap();
        assert_eq!(
            sent[2..],
            [
                format!("PATCH /users/me/calendarList/{FAMILY}"),
                r#"{"summaryOverride":"Home"}"#.into(),
            ]
        );
    }
}

/// A name the user gave their own calendar would hide the new one.
#[test]
fn a_rename_reaches_the_name_shown() {
    let held = json!({
        "id": JANE, "summary": "Jane", "summaryOverride": "Mine",
        "primary": true, "accessRole": "owner",
    });
    let (answered, sent) = google(
        json!({ "op": "rename", "url": format!("google://{JANE}/{JANE}"), "name": "Me" }),
        [ok(held), ok(json!({})), ok(json!({}))],
    );

    answered.unwrap();
    assert_eq!(
        sent,
        [
            get(JANE),
            format!("PATCH /calendars/{JANE}"),
            r#"{"summary":"Me"}"#.into(),
            format!("PATCH /users/me/calendarList/{JANE}"),
            r#"{"summaryOverride":"Me"}"#.into(),
        ]
    );
}

/// A color goes to the user's list, in Google's two parts, and nothing of
/// the entry with it.
#[test]
fn a_color_is_the_users_own() {
    let (answered, sent) = google(
        json!({ "op": "recolor", "url": url(), "color": "#8cad36" }),
        [ok(json!({ "id": FAMILY }))],
    );

    answered.unwrap();
    assert_eq!(
        sent,
        [
            format!("PATCH /users/me/calendarList/{FAMILY}?colorRgbFormat=true"),
            r##"{"backgroundColor":"#8cad36","foregroundColor":"#000000"}"##.into(),
        ]
    );
    refused(
        json!({ "op": "recolor", "url": url(), "color": "olive" }),
        [],
    );
}

#[test]
fn a_calendar_of_the_users_is_deleted() {
    let (answered, sent) = google(
        json!({ "op": "delete", "url": url() }),
        [entry("Jane@Example.com", "owner"), jane(), done()],
    );

    answered.unwrap();
    assert_eq!(sent[2], format!("DELETE /calendars/{FAMILY}"));
}

/// The bridge refuses by itself what the page does not offer: the primary
/// calendar, someone else's even managed, and one Google names no owner of.
#[test]
fn a_calendar_not_the_users_to_delete_is_refused() {
    let delete = json!({ "op": "delete", "url": url() });

    refused(
        json!({ "op": "delete", "url": format!("google://{JANE}/{JANE}") }),
        [jane()],
    );
    for role in ["reader", "writer", "owner"] {
        refused(delete.clone(), [entry(BRUNO, role), jane()]);
    }
    refused(
        delete,
        [ok(json!({ "id": FAMILY, "accessRole": "owner" })), jane()],
    );
}

/// Someone else's calendar leaves the list, never one of the user's, which
/// nothing would show anymore.
#[test]
fn only_someone_elses_calendar_leaves_the_list() {
    let unlist = json!({ "op": "unlist", "url": url() });
    let (answered, sent) = google(unlist.clone(), [entry(BRUNO, "owner"), jane(), done()]);

    answered.unwrap();
    assert_eq!(sent[2], format!("DELETE /users/me/calendarList/{FAMILY}"));
    refused(unlist, [entry(JANE, "owner"), jane()]);
    refused(
        json!({ "op": "unlist", "url": format!("google://{JANE}/{JANE}") }),
        [jane()],
    );
}

/// The people are neither the calendar itself, its owner, everyone nor a
/// domain; a group and a role the app does not grant are left as they are.
#[test]
fn the_people_are_those_it_is_shared_with() {
    let user = |address: &str, role: &str| {
        json!({
            "id": format!("user:{address}"), "role": role,
            "scope": { "type": "user", "value": address },
        })
    };
    let first = json!({ "nextPageToken": "next", "items": [
        user(JANE, "owner"),
        user(FAMILY, "owner"),
        { "id": "default", "role": "freeBusyReader", "scope": { "type": "default" } },
        { "id": "domain:example.com", "role": "reader",
          "scope": { "type": "domain", "value": "example.com" } },
        user("lea@example.net", "writer"),
    ] });
    let second = json!({ "items": [
        user("gone@example.net", "none"),
        user("ana@example.net", "writerWithoutPrivateAccess"),
        { "id": "group:team@example.net", "role": "reader",
          "scope": { "type": "group", "value": "team@example.net" } },
    ] });

    let (answered, sent) = google(
        json!({ "op": "people", "url": url() }),
        [entry(JANE, "owner"), jane(), ok(first), ok(second)],
    );
    let people: Vec<_> = answered
        .unwrap()
        .people
        .unwrap()
        .into_iter()
        .map(|person| (person.id, person.role, person.fixed))
        .collect();

    assert_eq!(
        people,
        [
            ("user:lea@example.net".into(), "writer".into(), false),
            (
                "user:ana@example.net".into(),
                "writerWithoutPrivateAccess".into(),
                true
            ),
            ("group:team@example.net".into(), "reader".into(), true),
        ]
    );
    assert_eq!(sent[2], format!("GET /calendars/{FAMILY}/acl"));
    assert_eq!(
        sent[3],
        format!("GET /calendars/{FAMILY}/acl?pageToken=next")
    );
}

/// Google emails an address the calendar is shared with.
#[test]
fn an_address_is_granted_a_role() {
    let (answered, sent) = google(
        json!({
            "op": "share", "url": url(), "address": "ana@example.net", "role": "reader",
        }),
        [entry(JANE, "owner"), jane(), ok(json!({}))],
    );

    answered.unwrap();
    assert_eq!(
        sent[2..],
        [
            format!("POST /calendars/{FAMILY}/acl?sendNotifications=true"),
            r#"{"scope":{"type":"user","value":"ana@example.net"},"role":"reader"}"#.into(),
        ]
    );
}

/// Inserting a rule replaces the address's own, so no insert reaches the
/// owner, the calendar or the user.
#[test]
fn no_share_replaces_the_access_a_calendar_stands_on() {
    for address in [JANE, "BRUNO@example.com", FAMILY] {
        let share = json!({
            "op": "share", "url": url(), "address": address, "role": "reader",
        });
        refused(share, [entry(BRUNO, "owner"), jane()]);
    }
    for (address, role) in [("ana", "reader"), ("ana@example.net", "none")] {
        refused(
            json!({ "op": "share", "url": url(), "address": address, "role": role }),
            [],
        );
    }
}

#[test]
fn a_person_changes_role_then_leaves() {
    let lea = || {
        ok(json!({
            "id": "user:lea@example.net", "role": "writer",
            "scope": { "type": "user", "value": "lea@example.net" },
        }))
    };
    let path = format!("/calendars/{FAMILY}/acl/user:lea@example.net");

    let (answered, sent) = google(
        json!({
            "op": "role", "url": url(), "person": "user:lea@example.net", "role": "reader",
        }),
        [entry(JANE, "owner"), jane(), lea(), ok(json!({}))],
    );
    answered.unwrap();
    assert_eq!(
        sent[3..],
        [
            format!("PATCH {path}?sendNotifications=true"),
            r#"{"role":"reader"}"#.into(),
        ]
    );

    let (answered, sent) = google(
        json!({ "op": "unshare", "url": url(), "person": "user:lea@example.net" }),
        [entry(JANE, "owner"), jane(), lea(), done()],
    );
    answered.unwrap();
    assert_eq!(sent[3], format!("DELETE {path}"));
}

/// Everyone's access, a domain's, a group's and the owner's stay whatever
/// rule the app names.
#[test]
fn a_rule_that_is_no_persons_is_never_touched() {
    for (id, scope, role) in [
        ("default", json!({ "type": "default" }), "reader"),
        (
            "domain:example.com",
            json!({ "type": "domain", "value": "example.com" }),
            "reader",
        ),
        (
            "group:team@example.net",
            json!({ "type": "group", "value": "team@example.net" }),
            "writer",
        ),
        (
            "user:jane@example.com",
            json!({ "type": "user", "value": JANE }),
            "owner",
        ),
    ] {
        let rule = || ok(json!({ "id": id, "scope": scope, "role": role }));
        refused(
            json!({ "op": "unshare", "url": url(), "person": id }),
            [entry(JANE, "owner"), jane(), rule()],
        );
        refused(
            json!({ "op": "role", "url": url(), "person": id, "role": "reader" }),
            [entry(JANE, "owner"), jane(), rule()],
        );
    }
}

/// A change whose answer is lost is sent once, and its failure names no
/// status: nothing says whether it landed.
#[test]
fn a_lost_answer_sends_nothing_again() {
    let create = json!({ "op": "create", "name": "Family" });
    let share = json!({
        "op": "share", "url": url(), "address": "ana@example.net", "role": "reader",
    });

    for end in [Step::End, Step::Fail] {
        let (answered, sent) = google(create.clone(), [end]);
        assert_eq!(answered.err().unwrap().status, None);
        assert_eq!(sent.len(), 2, "{sent:?}");
    }
    let (answered, sent) = google(share, [entry(JANE, "owner"), jane(), Step::Fail]);
    assert_eq!(answered.err().unwrap().status, None);
    assert_eq!(sent.len(), 4, "{sent:?}");
}

/// Google's own refusal crosses with its status.
#[test]
fn a_refusal_of_googles_keeps_its_status() {
    let body = r#"{"error":{"code":403,"message":"Forbidden"}}"#;
    let (answered, _) = google(
        json!({ "op": "delete", "url": url() }),
        [entry(JANE, "owner"), jane(), http(403, body)],
    );

    assert_eq!(answered.err().unwrap().status, Some(403));
}

/// What the page offers, read off the listing.
#[test]
fn the_rights_follow_whose_the_calendar_is() {
    let primary = rights(json!({ "id": JANE, "primary": true, "accessRole": "owner" }));
    assert!(primary.owned && primary.share && !primary.delete && !primary.unlist);
    assert_eq!(primary.owner, None);

    let family = rights(json!({ "id": FAMILY, "dataOwner": JANE, "accessRole": "owner" }));
    assert!(family.owned && family.share && family.delete && !family.unlist);

    let managed = rights(json!({ "id": FAMILY, "dataOwner": BRUNO, "accessRole": "owner" }));
    assert!(!managed.owned && managed.share && !managed.delete && managed.unlist);
    assert_eq!(managed.owner.as_deref(), Some(BRUNO));

    // NOTE: another user's primary calendar names no data owner, its id
    // being theirs.
    let bruno = rights(json!({ "id": BRUNO, "accessRole": "writer" }));
    assert!(!bruno.owned && !bruno.share && !bruno.delete && bruno.unlist);
    assert_eq!(bruno.owner.as_deref(), Some(BRUNO));
    assert_eq!(bruno.access, "writer");

    let holidays = rights(json!({
        "id": "en.usa#holiday@group.v.calendar.google.com", "accessRole": "reader",
    }));
    assert!(holidays.unlist && holidays.rename && holidays.recolor);
    assert_eq!(holidays.owner, None);
}

/// No other backend is wired, and a task list is no calendar: nothing is
/// sent.
#[test]
fn another_backend_and_a_task_list_refuse_every_change() {
    for base in [
        "msgraph://jane@example.com",
        "jmap://api.example.com",
        "https://dav.example.com/",
    ] {
        let create = json!({ "op": "create", "name": "Family" });
        let (answered, sent) = send(base, create, []);
        assert_eq!(answered.err().unwrap().status, Some(501));
        assert!(sent.is_empty());
    }

    let tasks = "google://jane@example.com/tasks/list";
    let (answered, sent) = google(json!({ "op": "delete", "url": tasks }), []);
    assert_eq!(answered.err().unwrap().status, Some(501));
    assert!(sent.is_empty());
}
