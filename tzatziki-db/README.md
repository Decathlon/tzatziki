# tzatziki-db

Cucumber step definitions for table-level SQL/JDBC database testing **without JPA or Spring**.

## Supported databases

Only **PostgreSQL** is supported: cleanup uses `TRUNCATE ... RESTART IDENTITY CASCADE` and trigger management uses
`ALTER TABLE ... DISABLE|ENABLE TRIGGER ALL`. Other databases will fail on cleanup and trigger steps.

Before each scenario, only the tables having rows or a used sequence are cleaned. TRUNCATE recreates the files of
every table it empties, which is slow on many small tables: `DatabaseCleaner.setStrategy(CleanStrategy.DELETE)` uses
`DELETE` with `session_replication_role = replica` (superuser required, like trigger management) and restarts the
sequences instead. Unlike `TRUNCATE ... CASCADE`, it does not empty the tables referencing the cleaned ones when they
are excluded from cleaning or in a schema not cleaned. `ENABLE ALWAYS` and `ENABLE REPLICA` triggers are still fired by
these `DELETE`s: keep the default `TRUNCATE` strategy if your schema has some on `DELETE`. PostgreSQL can also
reuse the space freed by the `DELETE`s, so the queries without `ORDER BY` might not return the rows in their insertion order.

## Dependency

```xml
<dependency>
    <groupId>com.decathlon.tzatziki</groupId>
    <artifactId>tzatziki-db</artifactId>
    <version>${tzatziki.version}</version>
    <scope>test</scope>
</dependency>
```

## Configuration

Register your `DataSource` with `DatabaseSteps.registerDataSource(...)` in your test setup:

```java
public class DatabaseTestSteps {

    static {
        DataSource dataSource = ...;
        DatabaseSteps.registerDataSource(dataSource);
        DatabaseSteps.schemasToClean = List.of("public");
    }
}
```

The JDBC backend commits each insertion and explicit truncate even when the DataSource uses
`autoCommit=false`, and rolls back the entire insertion if any row fails. Rows are inserted in their input
order. Omitted columns use database defaults; explicitly supplied `null` values remain SQL `NULL`. Values are
cast by PostgreSQL to the column types.

## Available Steps

```gherkin
Given that the products table will contain:
  | id | name   | price |
  | 1  | Widget | 9.99  |

Given that the products table will contain only:
  | id | name   | price |
  | 1  | Widget | 9.99  |

Then the products table contains:
  | id | name   | price |
  | 1  | Widget | 9.99  |

Then the products table contains nothing

Then product_list is the products table content

Then the store.products table contains:
  | id | name   |
  | 1  | Widget |

Given that the triggers are enabled
Given that the triggers are disabled
```

Table names may be schema-qualified (`schema.table`). Table and column names are used as is in the SQL statements.
