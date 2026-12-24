-- Whether the stored sector is the resident's answer or only the app's guess.
--
-- Without it, a sector the app guessed (after switching town, or a new
-- account's default) was saved like a real choice and came back from the
-- server as one: the "this is not your sector yet" warning disappeared on the
-- next sign-in, and reminders followed another street's day.
--
-- Existing rows stay false: they were saved before the app made guesses it
-- could tell apart, and the residents behind them have been using them.
alter table user_preference add column sector_assumed boolean not null default false;
