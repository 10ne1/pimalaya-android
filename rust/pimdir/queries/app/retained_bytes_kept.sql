-- RETAINED_BYTES without the messages', which no one is asked to free
-- (PURGE_RETAINED_OF).
SELECT coalesce(sum(o.size), 0) AS bytes FROM objects o WHERE o.id IN
    (SELECT i.object FROM items i JOIN collections c ON c.id = i.collection
     WHERE i.retained_at IS NOT NULL AND i.object IS NOT NULL
       AND c.kind <> 'message/rfc822');
