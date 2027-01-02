---
title: Migrations and checked queries
description: Changing the tables of a database step by step, and comparing all queries with it.
---

Two commands help a [project](/docs/start/projects/) with its [database](/docs/library/sql/): `jez sql migrate` brings the tables up to date, and `jez sql check` finds queries that don't fit them.

## Migrations

The tables of a program change with it. Each change is a file in the folder `migrations`, with a number in front: `001_users.sql`, `002_cities.sql`. `jez sql migrate` runs those that haven't run on the database yet:

```sh
export DATABASE_URL=postgres://me:secret@localhost/shop
jez sql migrate
```

A program can do the same when it starts, with `db.migrate("migrations")?`. That gives the names of the files that have run. The table `jez_migrations` remembers each filename and checksum. Keep applied files unchanged, including their names. After `001_users.sql` has run, neither `1_users.sql` nor `001_people.sql` can reuse its number. Give each new file a higher number.

- PostgreSQL and SQLite normally run each file in one transaction. PostgreSQL takes an advisory lock. SQLite allows one writer at a time.
- A file starting with `-- no transaction` runs outside a transaction. Use it for a single command that needs this, such as PostgreSQL's `create index concurrently`. PostgreSQL holds a session lock while it runs. On SQLite, run only one such migration runner at a time.
- [MySQL and MariaDB](/docs/library/sqlite-mysql/#mysql-and-mariadb) always run migration files outside a transaction and take a named lock for each file.

Run nontransactional migrations outside `db.transaction`. The runner records a checksum starting with `pending:` before it runs a file this way. If the command fails or the runner stops before recording success, further migrations stop before applying new changes.

Check the database before retrying. If the command completed, verify the file and remove the `pending:` prefix from that row's checksum. If it did not complete, undo any partial changes and remove the pending row before running the migration again. Keep other migration runners stopped during recovery.

## Checking queries

`jez sql` uses the package in `dependencies` that fits the address, such as `postgres` for `postgres://…`.

The compiler doesn't need a database, so it can't know whether a column exists. `jez sql check` asks the one in `DATABASE_URL` about all queries of the project, without running them:

```text
src/main.jez:19:9: column "nam" of relation "users" does not exist, at: nam = $1
  print(db.run("update users set nam = $name"))
        ^
```

It checks the same SQL that the program sends later: what is written as a text, and what `db.from`, `insert` and the others make out of records, with their `where`, `join` and `groupBy`. So it finds wrong names, and wrong types of columns and values. Queries that are put together while the program runs can only be checked then, so it says how many there are. Without `DATABASE_URL`, both commands use `sql.database` of [`project.jp`](/docs/start/projects/).
