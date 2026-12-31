-- Hibernate gives message_type a check that lists the types that existed when the table was created, and
-- ddl-auto=update never changes it. Older databases would then refuse every newer type of message.
-- The MessageType enum already makes sure only known types are saved.
ALTER TABLE chat_messages DROP CONSTRAINT IF EXISTS chat_messages_message_type_check;
