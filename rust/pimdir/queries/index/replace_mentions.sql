-- Drops what a message was last read to name, for the ids written next.
DELETE FROM mention WHERE link_id = :link_id;
