-- Unexpected worker errors while delivering a notification (not provider outcomes): drives backoff and give-up.
alter table notification add column worker_errors int not null default 0;
