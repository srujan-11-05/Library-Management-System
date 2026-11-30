-- Run this once while connected to the PostgreSQL maintenance database (usually "postgres").
-- CREATE DATABASE cannot run inside a transaction.
CREATE DATABASE library_management
    WITH ENCODING 'UTF8'
    TEMPLATE template0;
