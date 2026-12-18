-- The local stack's databases and user (local/settings.xml). The password is the stack.properties default.
CREATE USER 'devlocal'@'%' IDENTIFIED BY 'platform';
GRANT ALL ON *.* TO 'devlocal'@'%' WITH GRANT OPTION;
CREATE DATABASE devlocal;
CREATE DATABASE devlocaltables;
