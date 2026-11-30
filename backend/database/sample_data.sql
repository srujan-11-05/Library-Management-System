-- Optional testing data. Run only after schema.sql.
-- These sample settings are examples, not production policy.
-- No admin/student accounts are inserted, so no password hashes are fabricated.

INSERT INTO public.books (
    isbn, title, author, publisher, category, publication_year, total_copies, available_copies
)
VALUES
    ('TEST-ISBN-0001', 'Sample Book: Java Basics', 'Test Author', 'Demo Press', 'Technology', 2024, 3, 3),
    ('TEST-ISBN-0002', 'Sample Book: Database Concepts', 'Test Author', 'Demo Press', 'Technology', 2023, 2, 2),
    ('TEST-ISBN-0003', 'Sample Book: Reading and Learning', 'Test Author', 'Demo Press', 'General', 2022, 1, 1)
ON CONFLICT (isbn) DO NOTHING;

INSERT INTO public.system_settings (setting_key, setting_value, description)
VALUES
    ('loan_period_days', '14', 'Example borrowing period in days.'),
    ('reminder_days_before_due', '7', 'Example number of days before a due date for a reminder.'),
    ('fine_daily_rate', '5.00', 'Example fine amount per overdue day.')
ON CONFLICT (setting_key) DO NOTHING;
