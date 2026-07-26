# Deportation Plugin

A modern deportation plugin for Minecraft servers with LibertyBans integration.

## Features

- **Modern Architecture**: Built with Cloud command framework and modern Java practices
- **LibertyBans Integration**: Seamlessly integrates with LibertyBans for punishment management
- **Flexible Configuration**: Highly configurable with YAML configuration
- **Time-based Deportations**: Support for temporary and permanent deportations
- **Player Restrictions**: Comprehensive restrictions for deported players
- **Auto-expiration**: Automatic removal of expired deportations
- **Reminder System**: Configurable reminder messages for deported players
- **Database Support**: MySQL database support with connection pooling

## Commands

- `/deport <player> --reason <reason> [--time <time>]` - Deport a player. `--reason` is
  required; omitting `--time` makes the deportation permanent.
- `/undeport <player>` - Remove deportation from a player
- `/checkdeport <player>` - Show a player's deportation status (reason, expiry, time
  remaining). Aliases: `/deportcheck`, `/deportstatus`

## Permissions

- `deportation.deport` - Allows deporting players
- `deportation.undeport` - Allows undeporting players
- `deportation.check` - Allows checking a player's deportation status
- `deportation.admin` - Full access to deportation features (grants the three above)

## Configuration

`config.yml` holds behaviour, `language.yml` holds every user-facing string (MiniMessage format).
Both are loaded with Configurate and merged against the shipped defaults, so new keys added by a
plugin update install themselves without discarding your edits.

> **Comments are not preserved on merge.** configurate-yaml 4.2.0 cannot write YAML comments, so keys
> merged into an *existing* config arrive undocumented. A fresh install gets a byte-verbatim copy of
> the shipped file, and the file header is preserved — but for documentation of newly added keys,
> consult the copy inside the jar. The plugin logs a warning pointing at it.

- **`reminder-ticks`** — interval for the appeal reminder. Non-positive values are clamped to the
  default rather than rejected. (Renamed from the nested `reminder.ticks`; a legacy value is
  migrated automatically with a warning.)
- **`deport-join-location`** — optional location deported players are sent to on join, applied with
  Paper's `teleportAsync`.
- **`deportation-group`** — LuckPerms group added for the duration of a deportation.
- **`allowed-commands`** — commands a deported player may still run. Matching is exact on the first
  token, after stripping any `namespace:` prefix; everything else is denied.
- **`deport-commands` / `undeport-commands`** — console commands run on each transition. These now
  run on **every** undeport path, including natural expiry, which previously skipped them.
- **`restrictions`** — individual toggles for each restriction (see below).
- **`database`** — MariaDB connection (renamed from `mysql`; a legacy section is migrated
  automatically with a warning). The default `?sslMode=trust` encrypts but does **not** verify the
  server certificate; the file documents `sslMode=verify-full` plus a truststore as the hardened
  alternative.

### Restrictions

Every restriction is individually toggleable under `restrictions:` and all default to `true`:
`damage-immunity`, `block-break`, `block-place`, `interact`, `inventory`, `item-pickup`,
`item-drop`, `chat`, `commands`, `sign-editing`, `book-editing`.

`damage-immunity` makes deported players invulnerable to all damage including void, drowning and
fall. It defaults to `true` only because that was the previous hard-coded behaviour — combined with
the invisibility feature it makes a deported player effectively unkillable, so it is worth a
deliberate decision.

## Upgrading to 2.0.0

**Back up your database first.** On first start the plugin creates a `deportation_schema_version`
table and applies four migrations. V1/V2 add `player_name` and convert legacy `-1` and `0` sentinels
in `time_to_release` / `libertybans_punishment_id` to `NULL` (`NULL` now means "permanent" and "no
punishment"). V3 drops the `online` column. V4 creates `deportation_history`. Existing tables are
migrated in place, not recreated, and every migration is written to be safely re-runnable. They have
been reviewed statement-by-statement and exercised against a fake JDBC driver, but have **not** been
executed against a live MariaDB instance — run them against a copy of your production table before
deploying.

**The database driver changed from MySQL Connector/J to MariaDB Connector/J.** Your `mysql:` section
is migrated to `database:` automatically, and the connection arguments are rewritten: the old
`useSSL=true` is **not** a valid MariaDB option — it resolves to `sslMode=VERIFY_FULL`, which would
refuse to connect without a CA truststore — so it becomes `sslMode=trust`, preserving the previous
encrypted-but-unverified behaviour. `characterEncoding` is dropped because MariaDB Connector/J 3.x
ignores it and negotiates `utf8mb4` unconditionally.

**Deportation history is now recorded and never pruned.** Every deport, amendment, undeport and
expiry is written to `deportation_history` with the acting operator, in the same transaction as the
state change, so the audit row and the state can never diverge. Previously an undeport simply deleted
the row and left no trace. Because nothing prunes it, the table grows with staff activity
indefinitely — intentional, but worth knowing.

Behaviour changes to be aware of:

- **New default-on restrictions.** `sign-editing`, `book-editing` and `item-drop` did not exist
  before and are now enabled by default, closing channels a muted player could otherwise use to
  keep talking. Set them to `false` under `restrictions:` to restore the old behaviour.
- **`inventory` now also covers inventory clicks**, not just opening containers. A deported player
  previously could still craft and rearrange their gear; they now cannot move items at all.
- **`item-pickup` and `chat` now send their denial messages.** Both previously cancelled silently.
- **Deportation mutes now carry the correct duration.** Every mute was previously created without a
  duration, which LibertyBans treats as permanent, so a temporary deportation produced a permanent
  mute that only ended because undeport explicitly cleared it.
- **Deportations are attributed to the acting staff member** in LibertyBans instead of Console.
- **Deporting a player ends any pre-existing LibertyBans mute.** LibertyBans permits only one active
  mute per player, so an existing staff mute is undone (it stays in `/history`, but stops being
  enforced) before the deportation mute is created. **It is not restored on undeport** — a
  moderator's 30-day mute can therefore end up shortened to the length of a deportation. The ended
  punishment ids are logged at `WARNING` and reported to the acting staff member so the action is
  never silent.
- **`mysql.close` has been removed** — it was never read. Connection lifecycle is now handled by
  MyBatis' pooled data source.
- **The `deportation.admin` permission now works**, granting the three command permissions as
  children.

## Dependencies

- **Paper**: 1.21.8
- **LibertyBans**: punishment management (required)
- **LuckPerms**: deportation group management (required)
- **MariaDB**: data persistence, via MyBatis and MariaDB Connector/J

Bundled and relocated into the jar: Cloud (commands), MyBatis, MariaDB Connector/J, Configurate.
Adventure/MiniMessage is deliberately **not** bundled — Paper supplies it.

## Building

```bash
./gradlew build
```

The built JAR is written to `build/libs/` as `Deportation-<version>.jar`.

## Installation

1. Place the JAR file in your server's `plugins` folder
2. Install LibertyBans plugin
3. Configure the plugin via `config.yml`
4. Restart your server

## Author

MinecraftCitiesNetwork (net.minecraftcitiesnetwork)

## Version

2.0.0
