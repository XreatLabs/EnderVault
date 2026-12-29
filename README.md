# EnderVaults

Open your ender chest anywhere, and unlock more of them.

EnderVaults gives players instant access to their normal Minecraft ender chest with `/ec` or by right-clicking with an ender chest in hand. On top of that, players can buy extra vaults (up to 45) or get them with a rank.

One jar for Spigot, Paper and Folia, Minecraft 1.7.10 to 26.x. No required dependencies.

## Features

- **Open anywhere**: `/ec`, or right-click the air with an ender chest in hand
- **Extra vaults**: separate storage for each one, bought with money or coins, or granted by permission
- **Sizes per rank**: 1 to 6 rows with a permission
- **Menu** showing all vaults and prices, with a confirmation before buying
- **Admin tools**: view and edit other players' vaults, even while they are offline
- **MySQL sync**: share vaults between all servers of a network (optional)
- **Safe storage**: vaults are saved on close, on disconnect, on shutdown and at intervals. Files are replaced atomically. Damaged files are never overwritten, and items that cannot be read or no longer fit are kept instead of deleted
- **Existing items stay put**: with file storage, vault 1 is the vanilla ender chest, so nothing needs to be migrated

## Commands

| Command | Description | Permission |
|---|---|---|
| `/ec` (`/echest`, `/enderchest`, `/ev`) | Open your ender chest | `endervaults.use` |
| `/ec <number>` | Open a vault | `endervaults.open.<number>` |
| `/ec list` | Show all vaults | `endervaults.use` |
| `/ec buy <number>` | Buy a vault | `endervaults.buy` |
| `/aec <player> [number]` | Open another player's vault | `endervaults.admin` |
| `/ec admin give <player> <number>` | Unlock vaults up to that number | `endervaults.admin` |
| `/ec admin reset <player>` | Lock all but vault 1 (items are kept) | `endervaults.admin` |
| `/ec admin clear <player> <number> confirm` | Delete the items in a vault | `endervaults.admin` |
| `/ec admin coins <give\|take\|set> <player> <amount>` | Change built-in coins | `endervaults.admin` |
| `/ec admin info <player>` | Show a player's vaults | `endervaults.admin` |
| `/ec admin import` | Copy local vault files into MySQL | `endervaults.admin` |
| `/ec admin reload` | Reload the configuration | `endervaults.admin` |

If another plugin such as EssentialsX also has `/ec`, use `/echest`, `/ev` or `/endervaults:ec`.

## Other permissions

| Permission | Default | Description |
|---|---|---|
| `endervaults.interact` | everyone | Open with an ender chest in hand |
| `endervaults.vaults.<number>` | nobody | Own that many vaults for free |
| `endervaults.rows.<1-6>` | nobody | Vaults with that many rows (set `vault-rows` lower first) |

## Optional integrations

- **Vault** and an economy plugin: buy vaults with money. Vault 1.7.3 does not start on Minecraft 1.7.10, so use an older Vault release there. On Folia use VaultUnlocked, because the original Vault does not run there
- **PlayerPoints**: buy vaults with coins. Alternatively use the built-in coins (`use-custom-coins`)
- **PlaceholderAPI**: `%endervaults_unlocked%`, `%endervaults_max_vaults%`, `%endervaults_coins%`, and any placeholder in menu titles

## Sharing vaults between servers

1. Set `storage.type: mysql` in `config.yml` on every server and fill in the connection details. MySQL 5.7+ and MariaDB work; no driver is needed.
2. Set `vault-1-is-enderchest: auto`, so that vault 1 is shared too. Items in the vanilla ender chest are moved into vault 1 when its owner opens it.
3. Restart the servers.
4. If you used file storage before, run `/ec admin import` on each server. It never overwrites vaults that already have contents in the database; those files are kept and listed in the console.

Use the same Minecraft version, plugin version and `config.yml` prices on all servers.

How it stays safe:

- A vault can only be open on one server at a time. Someone who switches servers waits briefly until the previous one has saved
- If the database is unreachable, open vaults close after about 45 seconds and no others open. Unsaved changes are kept in `plugins/EnderVaults/recovery` and sent once it is back
- If a server crashes, vaults that were open on it are available again after about a minute
- If a vault was changed elsewhere in the meantime, the newer contents win and the others are kept in `recovery` as a `.conflict` file

Money, PlayerPoints and player inventories are not synced by this plugin.

## Limitations

- While vault 1 is the vanilla ender chest, it is not shared between servers, and others can only open it while its owner is online, and not on Folia. `vault-1-is-enderchest: false` removes these limits
- On Folia only one person at a time can have a vault open

## Installation

Put the jar in the `plugins` folder and restart. Settings are in `plugins/EnderVaults/config.yml`.

## Building from source

Requires a JDK (8 or newer) and Maven.

```bash
git clone https://github.com/XreatLabs/EnderVault.git
cd EnderVault
mvn clean package
```

The jar is written to `target/EnderVaults-<version>.jar`.

The database tests are skipped unless `EV_TEST_MYSQL` is set to `host:port:database:user:password`.
