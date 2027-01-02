-- The ids a message names before it, by role, each in document order: its
-- References ids (`references`, the app's own role), then its In-Reply-To
-- ids (`in-reply-to`, Annex A.1).
SELECT value, role FROM summary_value
WHERE item = (SELECT id FROM items WHERE collection = :collection AND link_id = :link_id)
  AND role IN ('references', 'in-reply-to')
ORDER BY role DESC, position;
