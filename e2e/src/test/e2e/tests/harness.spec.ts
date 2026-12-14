// The suite's own tools, and a first start. When these fail, a failure elsewhere says nothing.
import { test, expect } from '@plugwright/runner';
import { grant, probe, readConfig, sql, state } from '../support/deportation.js';

test('harness: the plugin and what it depends on are enabled', async ({ player, server }) => {
    for (const plugin of ['Deportation', 'LibertyBans', 'LuckPerms']) {
        expect(await probe(server, 'enabled', plugin)).toBe('true');
    }
    expect((await state(server, player)).world).toBe('world');
    await grant(server, player, 'deportation.check');
});

test('startup: the schema is migrated', async ({ server }) => {
    const tables = (await sql(server, 'SHOW TABLES')).map(row => Object.values(row)[0]);
    expect(tables).toContain('deported_players');
    expect(tables).toContain('deportation_history');
});

test('startup: the operator file is untouched and references are written', async ({ server }) => {
    const config = readConfig(server, 'config.yml');
    expect(config).toContain('# A comment the plugin must leave alone.');
    // Missing from the staged file, so a plugin that still merged and saved would have added it.
    expect(config).not.toContain('reminder-ticks');
    expect(readConfig(server, 'defaults/config.yml')).toContain('reminder-ticks: 6000');
    expect(readConfig(server, 'language.yml')).toBe(readConfig(server, 'defaults/language.yml'));
});
