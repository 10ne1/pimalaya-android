//! # Managing calendars
//!
//! The calendars themselves rather than their events: what the user may do
//! with one ([`CalendarRights`]), the changes the app asks
//! ([`CalendarChange`]) and [`Calendars::manage`] routing them.
//!
//! A change is one request of the user's, sent at once and never staged, so
//! nothing here is retried. A backend states what it can do by the rights
//! it lists its calendars with.

use serde::{Deserialize, Serialize};

use crate::{
    account::{self, Backend},
    calendar::{Calendar, Calendars, gcal::Gcal, task_list_of},
    client::{Host, jmap::Jmap, msgraph::Msgraph, parse_url, webdav::Webdav},
    error::BridgeError,
};

/// What the user may do with a calendar itself, as its server states it.
#[derive(Clone, Debug, Default, Eq, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CalendarRights {
    /// The user's access, as the server spells it; empty where it has no one
    /// word for it (Graph, JMAP, CalDAV).
    pub access: String,
    /// Whether it is the account's primary or default calendar, never
    /// deleted.
    pub primary: bool,
    /// Whether it is the user's own, its name everyone's rather than the
    /// user's alone. Where the server does not say, as the backend reads it:
    /// what it does not say is never theirs to delete.
    pub owned: bool,
    /// Who shares it with the user, by address, when the server names them
    /// by one, which CalDAV does not.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub owner: Option<String>,
    /// Whether its name changes, for everyone or for the user alone.
    pub rename: bool,
    /// Whether its color changes.
    pub recolor: bool,
    /// Whether it is deleted with its events, for everyone.
    pub delete: bool,
    /// Whether it leaves the user's list, the calendar itself untouched.
    pub unlist: bool,
    /// Whether the user lists and changes the people it is shared with.
    pub share: bool,
}

/// One person, or group, a calendar is shared with.
#[derive(Clone, Debug, Eq, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CalendarPerson {
    /// What its server names the grant by.
    pub id: String,
    /// The address it is shared with.
    pub address: String,
    /// The access granted, as the server spells it.
    pub role: String,
    /// Whether the grant is shown and left as it is: a group's, or a role
    /// the app does not grant.
    pub fixed: bool,
}

/// One change of a calendar, or the people it is shared with read.
#[derive(Debug, Deserialize)]
#[serde(tag = "op", rename_all = "camelCase")]
pub enum CalendarChange {
    /// Creates a calendar by its name, its color a change of its own.
    Create {
        name: String,
        /// Whether it holds tasks rather than events, which CalDAV alone
        /// tells apart ([`Backend::types_calendars`]).
        #[serde(default)]
        tasks: bool,
    },
    /// Renames a calendar, for the user alone when it is someone else's.
    Rename { url: String, name: String },
    /// Recolors a calendar with a `#RRGGBB`.
    Recolor { url: String, color: String },
    /// Deletes a calendar of the user's, its events with it.
    Delete { url: String },
    /// Takes someone else's calendar off the user's list.
    Unlist { url: String },
    /// Lists the people a calendar is shared with.
    People { url: String },
    /// Shares a calendar with an address, which its server emails.
    Share {
        url: String,
        address: String,
        role: String,
    },
    /// Changes what a person may do.
    Role {
        url: String,
        person: String,
        role: String,
    },
    /// Takes a person's access away.
    Unshare { url: String, person: String },
}

impl CalendarChange {
    /// The calendar it changes, [`None`] for a new one.
    fn url(&self) -> Option<&str> {
        match self {
            Self::Create { .. } => None,
            Self::Rename { url, .. }
            | Self::Recolor { url, .. }
            | Self::Delete { url }
            | Self::Unlist { url }
            | Self::People { url }
            | Self::Share { url, .. }
            | Self::Role { url, .. }
            | Self::Unshare { url, .. } => Some(url),
        }
    }
}

/// What a change answers: nothing but for a create and a listing.
#[derive(Default, Serialize)]
pub struct CalendarChanged {
    /// The calendar created, with no color yet.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub calendar: Option<Calendar>,
    /// The people listed.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub people: Option<Vec<CalendarPerson>>,
}

/// The refusal of a change its backend has no request for, or of a task
/// list, which is no calendar: nothing is sent.
fn unmanaged() -> BridgeError {
    BridgeError {
        message: "Cannot manage a calendar on this backend".into(),
        status: Some(501),
        ..Default::default()
    }
}

/// What a create answers.
fn created(calendar: Calendar) -> CalendarChanged {
    CalendarChanged {
        calendar: Some(calendar),
        people: None,
    }
}

impl<H: Host> Calendars<'_, H> {
    /// Sends one change of a calendar.
    ///
    /// A change its backend has none of (Google alone shares, Graph and
    /// CalDAV take nothing off a list) and a task list of Graph's or Google's
    /// answer a 501.
    pub fn manage(&mut self, change: &CalendarChange) -> Result<CalendarChanged, BridgeError> {
        let account = self.account;
        let url = change.url().unwrap_or_default();

        if let CalendarChange::Create { name, .. } | CalendarChange::Rename { name, .. } = change
            && name.trim().is_empty()
        {
            return Err(BridgeError::refusal("A calendar needs a name"));
        }
        if task_list_of(account, url).is_some() {
            return Err(unmanaged());
        }

        match account.backend {
            Backend::Google => self.manage_google(change, url),
            Backend::Graph => self.manage_graph(change, url),
            Backend::Jmap => self.manage_jmap(change, url),
            Backend::Carddav => self.manage_caldav(change, url),
        }
    }

    fn manage_google(
        &mut self,
        change: &CalendarChange,
        url: &str,
    ) -> Result<CalendarChanged, BridgeError> {
        let account = self.account;
        let id = account::book_segment(account.base_url, url);
        let mut gcal = Gcal {
            client: self.client,
            token: account.auth.secret(),
        };
        match change {
            CalendarChange::Create { name, .. } => {
                let mut calendar = gcal.create_calendar(name)?;
                calendar.url = format!("{}/{}", account.base_url, calendar.id);
                return Ok(created(calendar));
            }
            CalendarChange::Rename { name, .. } => gcal.rename_calendar(id, name)?,
            CalendarChange::Recolor { color, .. } => gcal.recolor_calendar(id, color)?,
            CalendarChange::Delete { .. } => gcal.delete_calendar(id)?,
            CalendarChange::Unlist { .. } => gcal.unlist_calendar(id)?,
            CalendarChange::People { .. } => {
                return Ok(CalendarChanged {
                    calendar: None,
                    people: Some(gcal.list_people(id)?),
                });
            }
            CalendarChange::Share { address, role, .. } => {
                gcal.share_calendar(id, address, role)?
            }
            CalendarChange::Role { person, role, .. } => gcal.change_role(id, person, role)?,
            CalendarChange::Unshare { person, .. } => gcal.unshare_calendar(id, person)?,
        }
        Ok(CalendarChanged::default())
    }

    fn manage_graph(
        &mut self,
        change: &CalendarChange,
        url: &str,
    ) -> Result<CalendarChanged, BridgeError> {
        let account = self.account;
        let id = account::book_segment(account.base_url, url);
        let mut msgraph = Msgraph {
            client: self.client,
            token: account.auth.secret(),
        };
        match change {
            CalendarChange::Create { name, .. } => {
                let mut calendar = msgraph.create_calendar(name)?;
                calendar.url = format!("{}/{}", account.base_url, calendar.id);
                return Ok(created(calendar));
            }
            CalendarChange::Rename { name, .. } => msgraph.rename_calendar(id, name)?,
            CalendarChange::Recolor { color, .. } => msgraph.recolor_calendar(id, color)?,
            CalendarChange::Delete { .. } => msgraph.delete_calendar(id)?,
            _ => return Err(unmanaged()),
        }
        Ok(CalendarChanged::default())
    }

    fn manage_jmap(
        &mut self,
        change: &CalendarChange,
        url: &str,
    ) -> Result<CalendarChanged, BridgeError> {
        let account = self.account;
        let id = account::jmap_collection_id(url);
        let mut jmap = Jmap {
            client: self.client,
            session_url: account::jmap_session_url(account.base_url)?,
            auth: account.auth,
        };
        match change {
            CalendarChange::Create { name, .. } => {
                let mut calendar = jmap.calls()?.create_calendar(name)?;
                calendar.url = format!("{}/{}", account.base_url, calendar.url);
                return Ok(created(calendar));
            }
            CalendarChange::Rename { name, .. } => jmap.calls()?.rename_calendar(id, name)?,
            CalendarChange::Recolor { color, .. } => jmap.calls()?.recolor_calendar(id, color)?,
            CalendarChange::Delete { .. } => jmap.calls()?.delete_calendar(id)?,
            CalendarChange::Unlist { .. } => jmap.calls()?.unlist_calendar(id)?,
            _ => return Err(unmanaged()),
        }
        Ok(CalendarChanged::default())
    }

    fn manage_caldav(
        &mut self,
        change: &CalendarChange,
        url: &str,
    ) -> Result<CalendarChanged, BridgeError> {
        let account = self.account;
        let base_url = parse_url(account.base_url)?;
        let mut webdav = Webdav {
            client: self.client,
            auth: account.auth,
        };
        match change {
            CalendarChange::Create { name, tasks } => {
                let calendar = webdav.create_calendar(&base_url, name, *tasks)?;
                return Ok(created(calendar));
            }
            CalendarChange::Rename { name, .. } => {
                webdav.rename_calendar(&parse_url(url)?, name)?
            }
            CalendarChange::Recolor { color, .. } => {
                webdav.recolor_calendar(&parse_url(url)?, color)?
            }
            CalendarChange::Delete { .. } => webdav.delete_calendar(&base_url, &parse_url(url)?)?,
            _ => return Err(unmanaged()),
        }
        Ok(CalendarChanged::default())
    }
}

#[cfg(test)]
pub mod script;
