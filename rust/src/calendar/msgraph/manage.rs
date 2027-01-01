//! # Managing Microsoft Graph calendars
//!
//! The changes of a calendar itself ([`CalendarChange`]) through
//! `calendars`: its name, one of Graph's preset colors, its deletion.
//!
//! A calendar is the user's when its `owner` is the owner of their default
//! calendar: a personal account is often named there by another address
//! than the one signed in with. Every change of a calendar reads that first
//! and refuses by itself, whatever the app offered.
//!
//! A calendar shared with the user takes a name of their own and nothing
//! else. Graph does not document what deleting its entry does to the
//! owner's calendar, so none is ever deleted nor taken off the list.
//!
//! [`CalendarChange`]: crate::calendar::manage::CalendarChange

use io_msgraph::v1::{
    rest::users::calendars::{
        MsgraphCalendar, create::msgraph_calendar_create, delete::msgraph_calendar_delete,
        get::msgraph_calendar_get, update::msgraph_calendar_update,
    },
    send::{MsgraphRequest, msgraph_send},
};

use crate::{
    calendar::{Calendar, manage::CalendarRights, msgraph::graph_calendar},
    client::{
        Host,
        msgraph::{IO, Msgraph, graph_url},
    },
    error::BridgeError,
};

/// The app's eight hues, each by the color the app sends it as (ui/Hue.java)
/// and the preset it is kept as.
///
/// Each has a preset of its own, so that the hue picked is the one a listing
/// reads back: Graph documents no color for a preset, and two hues on one
/// could not be told apart. Graph has no olive nor violet, which take the
/// two presets left that are nearest, brown and gray.
const PRESETS: [(&str, &str); 8] = [
    ("#E67F60", "lightRed"),
    ("#E0C53F", "lightYellow"),
    ("#6D9E47", "lightBrown"),
    ("#3C9E70", "lightGreen"),
    ("#369BA8", "lightTeal"),
    ("#5E75D1", "lightBlue"),
    ("#A670CC", "lightGray"),
    ("#E0709F", "lightPink"),
];

impl<H: Host> Msgraph<'_, H> {
    /// Creates a calendar of the user's, its color a change of its own.
    pub fn create_calendar(&mut self, name: &str) -> Result<Calendar, BridgeError> {
        let auth = self.auth();
        let calendar = MsgraphCalendar {
            name: name.to_string().into(),
            ..Default::default()
        };
        let created = self.run(msgraph_calendar_create(IO, &auth, "me", &calendar))?;

        let user = owner(&created).map(String::from);
        graph_calendar(created, user.as_deref())
            .ok_or_else(|| "Graph created a calendar without an id".into())
    }

    /// Renames a calendar, for the user alone when it is someone else's;
    /// refused where Graph names no owner, nothing telling for whom.
    pub fn rename_calendar(&mut self, calendar: &str, name: &str) -> Result<(), BridgeError> {
        if !self.calendar_rights(calendar)?.rename {
            let message = "A calendar with no known owner keeps its name";
            return Err(BridgeError::refusal(message));
        }

        let patch = MsgraphCalendar {
            name: name.to_string().into(),
            ..Default::default()
        };
        self.patch_calendar(calendar, &patch)
    }

    /// Recolors a calendar of the user's with the preset of one of the
    /// app's hues ([`PRESETS`]).
    pub fn recolor_calendar(&mut self, calendar: &str, color: &str) -> Result<(), BridgeError> {
        let preset = PRESETS
            .iter()
            .find(|(hue, _)| hue.eq_ignore_ascii_case(color));
        let Some((_, preset)) = preset else {
            let message = format!("Graph has no preset for the color {color}");
            return Err(BridgeError::refusal(message));
        };
        if !self.calendar_rights(calendar)?.recolor {
            let message = "A calendar of someone else's keeps its color";
            return Err(BridgeError::refusal(message));
        }

        let patch = MsgraphCalendar {
            color: preset.to_string().into(),
            ..Default::default()
        };
        self.patch_calendar(calendar, &patch)
    }

    /// Deletes a calendar, refused on the default one, on one Graph does
    /// not say is the user's and on one it says stays.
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
            let message = "Graph does not let this calendar go";
            return Err(BridgeError::refusal(message));
        }

        let auth = self.auth();
        self.run(msgraph_calendar_delete(IO, &auth, "me", calendar))
            .map(drop)
    }

    fn patch_calendar(
        &mut self,
        calendar: &str,
        patch: &MsgraphCalendar,
    ) -> Result<(), BridgeError> {
        let auth = self.auth();
        self.run(msgraph_calendar_update(IO, &auth, "me", calendar, patch))
            .map(drop)
    }

    /// What the user may do with a calendar, read now, and their address
    /// off the default one.
    fn calendar_rights(&mut self, calendar: &str) -> Result<CalendarRights, BridgeError> {
        let auth = self.auth();
        let held = self.run(msgraph_calendar_get(IO, &auth, "me", calendar))?;
        if held.is_default_calendar == Some(true) {
            return Ok(rights(&held, owner(&held)));
        }

        let request = MsgraphRequest::get(&auth, graph_url("me/calendar")?);
        let default = self.run(msgraph_send::<_, MsgraphCalendar>(IO, request))?;
        Ok(rights(&held, owner(&default)))
    }
}

/// The address of a calendar's owner.
pub fn owner(calendar: &MsgraphCalendar) -> Option<&str> {
    let address = calendar.owner.as_ref()?.address.as_deref()?;
    Some(address).filter(|address| !address.is_empty())
}

/// What the user may do with a calendar, `user` the address Graph names
/// them by.
pub fn rights(calendar: &MsgraphCalendar, user: Option<&str>) -> CalendarRights {
    let primary = calendar.is_default_calendar == Some(true);
    let known = owner(calendar).zip(user);
    let owned = primary || known.is_some_and(|(owner, user)| owner.eq_ignore_ascii_case(user));
    let sharer = known.map(|(owner, _)| owner).filter(|_| !owned);

    CalendarRights {
        primary,
        owned,
        owner: sharer.map(String::from),
        rename: owned || sharer.is_some(),
        recolor: owned,
        delete: owned && !primary && calendar.is_removable == Some(true),
        ..Default::default()
    }
}

/// The color a calendar is listed with: its hue's when its preset is one
/// of [`PRESETS`], else the one Graph states, if any.
pub fn color(calendar: &MsgraphCalendar) -> Option<String> {
    let preset = calendar.color.as_deref();
    let hue = PRESETS.iter().find(|(_, name)| preset == Some(*name));
    let stated = calendar.hex_color.as_ref();

    hue.map(|(hue, _)| hue.to_string())
        .or_else(|| stated.filter(|color| !color.is_empty()).cloned())
}

#[cfg(test)]
mod tests;
