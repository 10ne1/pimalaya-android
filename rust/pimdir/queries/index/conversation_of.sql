-- The conversation of one message id, none for one alone.
SELECT thread FROM conversation WHERE id = :id;
