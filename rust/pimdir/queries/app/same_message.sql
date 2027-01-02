-- Whether the rows two collections hold under one key are surely one message:
-- their summaries state the same subject, date, sender and size, and no two
-- bodies. A sent copy and the one a list sent back share all but the size.
SELECT 1 FROM items i
JOIN items o ON o.link_id = i.link_id AND o.collection = :other
JOIN summary m ON m.item = i.id AND m.component = 'mail'
JOIN summary n ON n.item = o.id AND n.component = 'mail'
WHERE i.collection = :collection AND i.link_id = :link_id
  AND m.title IS n.title AND m.date IS n.date AND m.sender IS n.sender
  AND m.size = n.size
  AND (i.object IS NULL OR o.object IS NULL OR i.object = o.object);
