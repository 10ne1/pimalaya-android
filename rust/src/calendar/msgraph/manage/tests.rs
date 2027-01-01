//! # Microsoft Graph calendar management tests
//!
//! Each change sent through [`Calendars::manage`] over a scripted
//! transport: the requests Graph sees, in order, what the bridge refuses to
//! send whatever the app asks, and the hue a listing reads back.
//!
//! [`Calendars::manage`]: crate::calendar::Calendars::manage

use serde_json::{Value, from_value, json};

use crate::{
    calendar::{
        Calendar,
        manage::{
            CalendarChanged, CalendarRights,
            script::{done, http, ok, run, send},
        },
        msgraph::{graph_calendar, manage::PRESETS},
    },
    client::script::Step,
    error::{BridgeError, REFUSED},
};

/// The account signed in with, which Graph names by another address.
const BASE: &str = "msgraph://jane@example.com";

const JANE: &str = "outlook_1F2E@outlook.com";

const BRUNO: &str = "bruno@example.com";

/// The calendar `id` of `owner`, as Graph answers it, `more` over it.
fn held(id: &str, owner: &str, more: Value) -> Value {
    let mut calendar = json!({
        "id": id, "name": "Family", "color": "auto", "hexColor": "", "canEdit": true,
        "isDefaultCalendar": false, "isRemovable": true, "owner": { "address": owner },
    });
    let fields = calendar.as_object_mut().unwrap();
    fields.extend(more.as_object().unwrap().clone());
    calendar
}

fn family(owner: &str) -> Step {
    ok(held("family", owner, json!({})))
}

/// Jane's default calendar, whose owner is the address Graph names her by.
fn main() -> Value {
    held(
        "main",
        JANE,
        json!({ "isDefaultCalendar": true, "isRemovable": false }),
    )
}

fn graph(
    change: Value,
    steps: impl IntoIterator<Item = Step>,
) -> (Result<CalendarChanged, BridgeError>, Vec<String>) {
    send(BASE, change, steps)
}

fn change(op: &str, calendar: &str) -> Value {
    json!({
        "op": op, "url": format!("{BASE}/{calendar}"), "name": "Home", "color": "#5E75D1",
        "address": "ana@example.net", "person": "ana", "role": "reader",
    })
}

/// Asserts that `change` is refused for good, `steps` its reads alone.
fn refused(change: Value, steps: impl IntoIterator<Item = Step>) {
    let (answered, sent) = graph(change, steps);
    let err = answered.err().unwrap();

    assert_eq!(err.status, Some(REFUSED));
    assert!(err.refused);
    assert!(sent.iter().all(|line| line.starts_with("GET ")), "{sent:?}");
}

fn rights(calendar: Value) -> CalendarRights {
    let calendar = graph_calendar(from_value(calendar).unwrap(), Some(JANE)).unwrap();
    calendar.rights.unwrap()
}

/// The account's calendars as listed, its task lists left empty.
fn listed(calendars: Value) -> Vec<Calendar> {
    let steps = [
        ok(json!({ "value": calendars })),
        ok(json!({ "value": [] })),
    ];
    let (listed, _) = run(BASE, steps, |calendars| calendars.list_calendars());
    listed.unwrap()
}

/// A created calendar answers where its events go.
#[test]
fn a_calendar_is_created_by_its_name() {
    let (answered, sent) = graph(
        json!({ "op": "create", "name": "Family" }),
        [http(201, &held("family", JANE, json!({})).to_string())],
    );
    let calendar = answered.unwrap().calendar.unwrap();

    assert_eq!(sent, ["POST /me/calendars", r#"{"name":"Family"}"#]);
    assert_eq!(calendar.url, format!("{BASE}/family"));
    assert_eq!(calendar.color, None);
    assert!(calendar.rights.unwrap().delete);
}

/// The name of a calendar shared with the user is theirs alone, so it goes
/// to their own copy as the name of one of theirs does.
#[test]
fn a_calendar_is_renamed_whoever_owns_it() {
    for owner in [JANE, BRUNO] {
        let (answered, sent) = graph(
            change("rename", "family"),
            [family(owner), ok(main()), ok(json!({ "id": "family" }))],
        );

        answered.unwrap();
        assert_eq!(
            sent,
            [
                "GET /me/calendars/family",
                "GET /me/calendar",
                "PATCH /me/calendars/family",
                r#"{"name":"Home"}"#,
            ]
        );
    }

    let (answered, sent) = graph(
        change("rename", "main"),
        [ok(main()), ok(json!({ "id": "main" }))],
    );
    answered.unwrap();
    assert_eq!(sent[1], "PATCH /me/calendars/main");
}

/// Graph takes a preset, never a color of the app's.
#[test]
fn a_color_goes_as_its_preset() {
    let (answered, sent) = graph(
        change("recolor", "family"),
        [family(JANE), ok(main()), ok(json!({ "id": "family" }))],
    );

    answered.unwrap();
    assert_eq!(
        sent[2..],
        ["PATCH /me/calendars/family", r#"{"color":"lightBlue"}"#]
    );
}

/// The hue picked is the one listed afterwards, whatever color Graph states
/// for the preset, which it does not document.
#[test]
fn each_hue_reads_back_from_the_preset_it_went_as() {
    for (hue, _) in PRESETS {
        let mut recolor = change("recolor", "family");
        recolor["color"] = hue.into();
        let (answered, sent) = graph(
            recolor,
            [family(JANE), ok(main()), ok(json!({ "id": "family" }))],
        );
        answered.unwrap();

        let mut patched: Value = serde_json::from_str(&sent[3]).unwrap();
        patched["hexColor"] = "#123456".into();
        let listed = listed(json!([main(), held("family", JANE, patched)]));
        assert_eq!(listed[1].color.as_deref(), Some(hue));
    }
}

/// The table is the app's own: a hue it does not name could not be picked.
#[test]
fn the_presets_are_those_of_the_apps_hues() {
    let hues = include_str!("../../../../../android/app/src/main/java/org/pimalaya/ui/Hue.java");
    let hues: Vec<_> = hues
        .lines()
        .filter_map(|line| {
            line.trim()
                .split_once("(R.string.hue_")?
                .1
                .split('"')
                .nth(1)
        })
        .collect();

    assert_eq!(hues, PRESETS.map(|(hue, _)| hue));
}

/// A color of Graph's that is no hue's preset is listed as stated, none as
/// none.
#[test]
fn a_color_of_graphs_own_is_listed_as_stated() {
    let listed = listed(json!([
        main(),
        held(
            "a",
            JANE,
            json!({ "color": "lightOrange", "hexColor": "#f7630c" })
        ),
        held("b", JANE, json!({ "color": "auto", "hexColor": "#8764b8" })),
    ]));
    let colors: Vec<_> = listed.iter().map(|one| one.color.as_deref()).collect();

    assert_eq!(colors, [None, Some("#f7630c"), Some("#8764b8")]);
}

#[test]
fn a_color_graph_cannot_keep_is_refused() {
    let mut olive = change("recolor", "family");
    olive["color"] = "olive".into();

    refused(olive, []);
    refused(change("recolor", "family"), [family(BRUNO), ok(main())]);
}

#[test]
fn a_calendar_of_the_users_is_deleted() {
    let (answered, sent) = graph(
        change("delete", "family"),
        [family(&JANE.to_uppercase()), ok(main()), done()],
    );

    answered.unwrap();
    assert_eq!(sent[2], "DELETE /me/calendars/family");
}

/// The bridge refuses by itself what the page does not offer: the default
/// calendar, someone else's, one naming no owner, one Graph says stays.
#[test]
fn a_calendar_not_the_users_to_delete_is_refused() {
    let removable = held("main", JANE, json!({ "isDefaultCalendar": true }));
    refused(change("delete", "main"), [ok(removable)]);

    let delete = change("delete", "family");
    refused(delete.clone(), [family(BRUNO), ok(main())]);
    for more in [
        json!({ "owner": null }),
        json!({ "isRemovable": false }),
        json!({ "isRemovable": null }),
    ] {
        let kept = held("family", JANE, more);
        refused(delete.clone(), [ok(kept), ok(main())]);
    }

    let nameless = held(
        "main",
        JANE,
        json!({ "isDefaultCalendar": true, "owner": null }),
    );
    refused(delete, [family(JANE), ok(nameless)]);
}

/// With no owner named, nothing says whose name would change.
#[test]
fn a_calendar_of_no_known_owner_keeps_its_name() {
    let unsaid = held("family", JANE, json!({ "owner": null }));
    refused(change("rename", "family"), [ok(unsaid), ok(main())]);
}

/// Graph shares nothing here and takes nothing off a list, and a task list
/// is no calendar: nothing is sent.
#[test]
fn what_graph_has_no_request_for_is_never_sent() {
    for op in ["unlist", "people", "share", "role", "unshare"] {
        let (answered, sent) = graph(change(op, "family"), []);
        assert_eq!(answered.err().unwrap().status, Some(501), "{op}");
        assert!(sent.is_empty());
    }
    for op in ["rename", "recolor", "delete"] {
        let (answered, sent) = graph(change(op, "tasks/list"), []);
        assert_eq!(answered.err().unwrap().status, Some(501), "{op}");
        assert!(sent.is_empty());
    }
}

/// A change whose answer is lost is sent once, and its failure names no
/// status: nothing says whether it landed.
#[test]
fn a_lost_answer_sends_nothing_again() {
    for end in [Step::End, Step::Fail] {
        let (answered, sent) = graph(json!({ "op": "create", "name": "Family" }), [end]);
        assert_eq!(answered.err().unwrap().status, None);
        assert_eq!(sent.len(), 2, "{sent:?}");
    }
    for op in ["rename", "recolor", "delete"] {
        let steps = [family(JANE), ok(main()), Step::Fail];
        let (answered, sent) = graph(change(op, "family"), steps);
        assert_eq!(answered.err().unwrap().status, None);
        let writes = sent.iter().filter(|line| !line.starts_with("GET "));
        assert_eq!(writes.filter(|line| !line.starts_with('{')).count(), 1);
    }
}

/// Graph's own refusal crosses with its status.
#[test]
fn a_refusal_of_graphs_keeps_its_status() {
    let body = r#"{"error":{"code":"ErrorFolderExists","message":"Taken"}}"#;
    let (answered, _) = graph(
        json!({ "op": "create", "name": "Family" }),
        [http(409, body)],
    );
    assert_eq!(answered.err().unwrap().status, Some(409));

    let body = r#"{"error":{"code":"ErrorAccessDenied","message":"Denied"}}"#;
    let (answered, _) = graph(
        change("delete", "family"),
        [family(JANE), ok(main()), http(403, body)],
    );
    assert_eq!(answered.err().unwrap().status, Some(403));
}

/// What the page offers, read off the listing: the address Graph names the
/// user by comes from their default calendar.
#[test]
fn the_rights_follow_whose_the_calendar_is() {
    let listed = listed(json!([
        held("family", JANE, json!({})),
        main(),
        held("bruno", BRUNO, json!({ "canEdit": false })),
    ]));
    let [family, main, bruno] = listed.try_into().ok().unwrap();

    let own = family.rights.unwrap();
    assert!(own.owned && own.rename && own.recolor && own.delete);
    assert!(!own.primary && !own.unlist && !own.share);
    assert_eq!(own.owner, None);

    let default = main.rights.unwrap();
    assert!(default.owned && default.primary && default.rename && default.recolor);
    assert!(!default.delete && !default.unlist);
    assert_eq!(main.role, "default");

    let shared = bruno.rights.unwrap();
    assert!(!shared.owned && shared.rename && !shared.recolor);
    assert!(!shared.delete && !shared.unlist && !shared.share);
    assert_eq!(shared.owner.as_deref(), Some(BRUNO));

    let unsaid = rights(held("odd", JANE, json!({ "owner": null })));
    assert_eq!(unsaid, CalendarRights::default());
}
