-- Takes back a staged removal: the item a source still binds is live again,
-- as its last listing left it. A retained item is left as it is.
UPDATE items SET deleted = 0
WHERE collection = :collection AND link_id = :link_id
  AND deleted = 1 AND retained_at IS NULL;
