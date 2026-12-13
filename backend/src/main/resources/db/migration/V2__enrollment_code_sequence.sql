-- Enrollment codes for prospects created by admins (STU-<n>). Concurrency-safe, unlike max()+1.
create sequence enrollment_code_seq start with 1001;
select setval('enrollment_code_seq', greatest(1000, coalesce((select max(substring(enrollment_code from 5)::int) from student where enrollment_code ~ '^STU-[0-9]+$'), 1000)));
