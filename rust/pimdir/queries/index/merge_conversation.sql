-- Moves every id of one conversation into another, a message naming both.
UPDATE conversation SET thread = :into WHERE thread = :thread;
