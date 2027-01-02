-- The conversation of every held message in one, by link id: what a list
-- groups its rows by, one missing being alone.
SELECT c.id, c.thread FROM conversation c
WHERE EXISTS (SELECT 1 FROM placement p WHERE p.link_id = c.id);
