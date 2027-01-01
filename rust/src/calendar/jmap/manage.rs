//! # Managing JMAP calendars
//!
//! The changes of a calendar itself ([`CalendarChange`]) through
//! `Calendar/set` (draft-ietf-jmap-calendars): its name, its color, its
//! deletion and the user's subscription to it.
//!
//! A calendar is the user's when its account is theirs (`isPersonal`, RFC
//! 8620 section 2) and `myRights` leave it to them. `mayDelete` alone is a
//! right its owner may hand to other people, so a deletion reads both first
//! and refuses by itself, whatever the app offered. A name and a color are
//! kept per user, which needs no such read.
//!
//! [`CalendarChange`]: crate::calendar::manage::CalendarChange

use std::collections::BTreeMap;

use io_jmap::{
    calendars::{
        JMAP_CALENDARS_CAPABILITY,
        calendar::{
            JmapCalendar,
            set::{
                JmapCalendarCreate, JmapCalendarSetArgs, JmapCalendarSetError,
                JmapCalendarSetItemError, JmapCalendarSetOutput, JmapCalendarUpdate,
                jmap_calendar_set,
            },
        },
    },
    rfc8620::{
        JMAP_CORE_CAPABILITY,
        error::JmapMethodError,
        get::{JmapGetOptions, jmap_get},
        session::JmapSession,
        set::JmapSetError,
    },
};
use serde::Deserialize;

use crate::{
    calendar::{Calendar, jmap::jmap_calendar, manage::CalendarRights},
    client::{
        Host,
        jmap::{IO, JmapCalls, sessions},
    },
    error::{BridgeError, coroutine_error},
};

/// The key a create is answered under.
const CREATED: &str = "c0";

/// A calendar as `Calendar/get` answers it.
#[derive(Deserialize)]
pub struct Listed {
    /// Whether the user subscribes to it, [`None`] when the server does not
    /// say, which io-jmap reads as not subscribed.
    #[serde(default, rename = "isSubscribed")]
    pub subscribed: Option<bool>,
    #[serde(flatten)]
    pub calendar: JmapCalendar,
}

impl<H: Host> JmapCalls<'_, '_, H> {
    /// The calendars named by `ids`, every one without.
    pub fn calendars(&mut self, ids: Option<Vec<String>>) -> Result<Vec<Listed>, BridgeError> {
        let account = self
            .session
            .account_for(JMAP_CALENDARS_CAPABILITY)
            .map_err(|err| coroutine_error(&err))?;
        let using = vec![
            JMAP_CORE_CAPABILITY.into(),
            JMAP_CALENDARS_CAPABILITY.into(),
        ];
        let opts = JmapGetOptions {
            ids,
            properties: None,
        };
        let coroutine = jmap_get::<_, Listed>(
            IO,
            account.into(),
            &self.auth,
            &self.session.api_url,
            "Calendar/get",
            using,
            opts,
        );
        let out = self.jmap.run(&self.session.api_url, coroutine)?;
        Ok(out.list)
    }

    /// Creates a calendar of the user's, its color a change of its own.
    pub fn create_calendar(&mut self, name: &str) -> Result<Calendar, BridgeError> {
        let calendar = JmapCalendarCreate {
            name: Some(name.into()),
            ..Default::default()
        };
        let mut out = self.set_calendars(JmapCalendarSetArgs {
            create: Some(BTreeMap::from([(CREATED.to_string(), calendar)])),
            ..Default::default()
        })?;

        if let Some(err) = out.not_created.get(CREATED) {
            return Err(item_failure("The server refused the new calendar", err));
        }
        let created = out.created.remove(CREATED);
        let created = created.filter(|created| created.id.is_some());
        let created = created.ok_or("The server created the calendar under no id")?;
        let created = JmapCalendar {
            name: Some(name.into()),
            ..created
        };
        Ok(jmap_calendar(&self.session, created))
    }

    /// Renames a calendar, for the user alone when it is someone else's.
    pub fn rename_calendar(&mut self, calendar: &str, name: &str) -> Result<(), BridgeError> {
        let patch = JmapCalendarUpdate {
            name: Some(name.into()),
            ..Default::default()
        };
        self.update_calendar(calendar, patch)
    }

    /// Recolors a calendar, for the user alone when it is someone else's.
    pub fn recolor_calendar(&mut self, calendar: &str, color: &str) -> Result<(), BridgeError> {
        let patch = JmapCalendarUpdate {
            color: Some(Some(color.into())),
            ..Default::default()
        };
        self.update_calendar(calendar, patch)
    }

    /// Deletes a calendar and its events, refused on the default one, on
    /// someone else's and on one the server does not let the user delete.
    pub fn delete_calendar(&mut self, calendar: &str) -> Result<(), BridgeError> {
        let rights = self.calendar_rights(calendar)?;
        if rights.primary {
            let message = "The default calendar is never deleted";
            return Err(BridgeError::refusal(message));
        }
        if !rights.owned {
            let message = "A calendar of someone else's is never deleted";
            return Err(BridgeError::refusal(message));
        }
        if !rights.delete {
            let message = "The server does not let the user delete this calendar";
            return Err(BridgeError::refusal(message));
        }

        let out = self.set_calendars(JmapCalendarSetArgs {
            destroy: Some(vec![calendar.into()]),
            on_destroy_remove_events: Some(true),
            ..Default::default()
        })?;
        if let Some(err) = out.not_destroyed.get(calendar) {
            let what = "The server refused to delete the calendar";
            return Err(item_failure(what, err));
        }
        match out.destroyed.iter().any(|id| id == calendar) {
            true => Ok(()),
            false => Err(unsaid(calendar)),
        }
    }

    /// Ends the user's subscription to a calendar, refused on one of their
    /// own, which nothing would show anymore.
    pub fn unlist_calendar(&mut self, calendar: &str) -> Result<(), BridgeError> {
        if !self.calendar_rights(calendar)?.unlist {
            let message = "A calendar of the user's own stays on their list";
            return Err(BridgeError::refusal(message));
        }

        let patch = JmapCalendarUpdate {
            is_subscribed: Some(false),
            ..Default::default()
        };
        self.update_calendar(calendar, patch)
    }

    fn update_calendar(
        &mut self,
        calendar: &str,
        patch: JmapCalendarUpdate,
    ) -> Result<(), BridgeError> {
        let out = self.set_calendars(JmapCalendarSetArgs {
            update: Some(BTreeMap::from([(calendar.to_string(), patch)])),
            ..Default::default()
        })?;

        if let Some(err) = out.not_updated.get(calendar) {
            return Err(item_failure("The server refused the change", err));
        }
        match out.updated.contains_key(calendar) {
            true => Ok(()),
            false => Err(unsaid(calendar)),
        }
    }

    /// What the user may do with a calendar, read now; 404 when it is gone.
    fn calendar_rights(&mut self, calendar: &str) -> Result<CalendarRights, BridgeError> {
        let held = self.calendars(Some(vec![calendar.into()]))?;
        let held = held.into_iter().next().ok_or_else(|| gone(calendar))?;
        Ok(rights(&self.session, &held.calendar))
    }

    fn set_calendars(
        &mut self,
        args: JmapCalendarSetArgs,
    ) -> Result<JmapCalendarSetOutput, BridgeError> {
        let api_url = &self.session.api_url;
        let coroutine = jmap_calendar_set(IO, &self.session, &self.auth, args);
        self.jmap.try_run(api_url, coroutine)?.map_err(|err| {
            sessions().forget(api_url);
            set_failure(&err)
        })
    }
}

/// What the user may do with a calendar of the session's account.
///
/// In their own account it is theirs unless `myRights` say it is neither
/// theirs to share nor to delete, which a server putting other people's
/// calendars there would say. Rights left unsaid say nothing of it, and let
/// nobody delete it.
pub fn rights(session: &JmapSession, calendar: &JmapCalendar) -> CalendarRights {
    let account = session.account_for(JMAP_CALENDARS_CAPABILITY).ok();
    let account = account.and_then(|id| session.accounts.get(id));
    let personal = account.is_some_and(|account| account.is_personal);
    let writable = !account.is_some_and(|account| account.is_read_only);

    let primary = calendar.is_default;
    let held = &calendar.my_rights;
    let unsaid = !held.may_read_items;
    let owned = personal && (primary || held.may_share || held.may_delete || unsaid);
    let sharer = account.filter(|account| !account.is_personal && !account.name.is_empty());

    CalendarRights {
        primary,
        owned,
        owner: sharer.map(|account| account.name.clone()),
        rename: writable,
        recolor: writable,
        delete: owned && held.may_delete && !primary && writable,
        unlist: !owned && !primary && writable,
        ..Default::default()
    }
}

/// Whether a calendar is on the user's list: any but one of someone else's
/// the server says they do not subscribe to. One of their own stays, which
/// nothing in the app would bring back.
pub fn on_list(calendar: &Listed, rights: &CalendarRights) -> bool {
    rights.owned || calendar.subscribed != Some(false)
}

/// One calendar a `Calendar/set` refused: gone (404), or refused for good,
/// which no answer lost reads as.
fn item_failure(what: &str, err: &JmapCalendarSetItemError) -> BridgeError {
    let message = format!("{what}: {err}");
    match err {
        JmapCalendarSetItemError::NotFound { .. } => BridgeError {
            message,
            status: Some(404),
            ..Default::default()
        },
        _ => BridgeError::refusal(message),
    }
}

/// A `Calendar/set` that failed as a whole. A method refused changed
/// nothing (RFC 8620 section 3.6.2) but on `serverPartialFail`, which is as
/// unsure as an answer lost.
fn set_failure(err: &JmapCalendarSetError) -> BridgeError {
    let failure = coroutine_error(err);
    match err {
        JmapCalendarSetError::Set(JmapSetError::Method(method))
            if !matches!(method, JmapMethodError::ServerPartialFail) =>
        {
            BridgeError::refusal(failure.message)
        }
        _ => failure,
    }
}

fn gone(calendar: &str) -> BridgeError {
    BridgeError {
        message: format!("Calendar {calendar} is gone from the server"),
        status: Some(404),
        ..Default::default()
    }
}

/// An answer naming the calendar neither changed nor refused, as unsure as
/// one lost: no status.
fn unsaid(calendar: &str) -> BridgeError {
    format!("The server did not say what became of calendar {calendar}").into()
}

#[cfg(test)]
mod tests;
