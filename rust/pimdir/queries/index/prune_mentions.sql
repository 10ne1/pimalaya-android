-- What a message names goes with its last placement.
DELETE FROM mention WHERE link_id = :link_id
  AND NOT EXISTS (SELECT 1 FROM placement p WHERE p.link_id = :link_id);
