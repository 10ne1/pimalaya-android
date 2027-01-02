-- Every placement of a message's conversation, its own alone when it is in
-- none, with the ids it names in order, one row per id, NULL for none.
SELECT p.link_id, p.collection, m.named FROM placement p
LEFT JOIN mention m ON m.link_id = p.link_id
WHERE p.link_id = :id
   OR p.link_id IN (SELECT c.id FROM conversation c
                    WHERE c.thread = (SELECT thread FROM conversation WHERE id = :id))
ORDER BY p.link_id, p.collection, m.position;
