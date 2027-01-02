-- The conversation of a message that left goes once no placement holds any
-- message of it.
DELETE FROM conversation
WHERE thread = (SELECT thread FROM conversation WHERE id = :id)
  AND NOT EXISTS (SELECT 1 FROM conversation c
                  JOIN placement p ON p.link_id = c.id
                  WHERE c.thread = (SELECT thread FROM conversation WHERE id = :id));
