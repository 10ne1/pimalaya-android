-- Agrees an item's sources with the body it holds, for a kind whose bodies no
-- one edits (a message): a base naming none is moved to it. A binding under a
-- provisional handle, whose create is to land yet, is left as it is.
UPDATE bindings SET
       base_object = (SELECT i.object FROM items i WHERE i.id = bindings.item)
WHERE item = (SELECT id FROM items WHERE collection = :collection AND link_id = :link_id)
  AND base_present = 1 AND base_object IS NULL AND substr(handle, 1, 1) <> char(1);
