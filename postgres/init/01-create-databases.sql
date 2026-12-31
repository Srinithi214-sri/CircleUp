-- Postgres runs this once, the first time it starts with an empty volume.
-- users_db is already created by POSTGRES_DB in docker-compose.yml.

CREATE DATABASE groups_db;
CREATE DATABASE expenses_db;
CREATE DATABASE notify_db;
CREATE DATABASE events_db;
CREATE DATABASE media_db;
CREATE DATABASE chats_db;
CREATE DATABASE calls_db;
