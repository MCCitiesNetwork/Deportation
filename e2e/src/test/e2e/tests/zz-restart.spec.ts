// Last, because each of these restarts the server and some leave it without the plugin for a while.
import { test, expect } from '@plugwright/runner';
import {
    activeMutes, deport, edited, historyEvents, historyLine, probe, readConfig, say, sees, sql, staff, state, text, uuidOf,
    writeConfig,
} from '../support/deportation.js';

const OPTIONS = { requires: { restart: true, consoleOutput: 'full' as const }, timeout: 360000 };
const UNREADABLE = 'Disabling Deportation: the configuration could not be loaded.';
const UNPREPARED = 'Disabling Deportation: the database could not be prepared.';

test('restart: a deportation is still in force, and one that ended meanwhile is not', OPTIONS, async ctx => {
    const { player, server } = ctx;
    const [mod, expiring] = [await staff(ctx), await ctx.createPlayer()];
    const uuid = await uuidOf(server, expiring);
    await deport(mod, player.username, { reason: 'kept', time: '1h' });
    // Over long before any server has started again.
    await deport(mod, expiring.username, { time: '5s' });
    await server.restart();

    // Released by the first check after the start, or by joining before it.
    await expiring.rejoin();
    await expect.poll(() => historyEvents(server, expiring.username), { timeout: 15000 }).toEqual(['DEPORT', 'EXPIRE']);
    expect(await activeMutes(server, uuid)).toHaveLength(0);
    expect((await state(server, expiring)).uuid).toBe(uuid);

    await mod.rejoin();
    await player.rejoin();
    expect(await sees(server, mod, player)).toBe(false);
    expect(await sees(server, mod, expiring)).toBe(true);
    await say(mod, `/checkdeport ${player.username}`);
    await expect(mod).toHaveReceivedMessage(text('check-deportation-status', {
        player: player.username, reason: 'kept', remaining: /\d+m \d+s/, id: /\d+/,
    }));
    await expect(mod).toHaveReceivedMessage(historyLine(text('history-event-deport'), mod.username, 'kept'));
});

test('startup: what stops the plugin, and what does not', OPTIONS, async ctx => {
    const { server } = ctx;
    const original = readConfig(server, 'config.yml');
    const enabled = () => probe(server, 'enabled', 'Deportation');
    const forget = () => sql(server, 'DELETE FROM deportation_schema_version WHERE version = 999');
    /** Restarts with a change made while the server is down. What was logged before no longer counts. */
    const restart = async (change: () => Promise<unknown>) => {
        server.resetCursor();
        await server.restart({ whileStopped: async () => { await change(); } });
    };
    try {
        // A configuration with a mistake in it. The plugin leaves the file alone.
        const mistaken = edited(server, 'config.yml', { 'database.port': 'default' });
        await restart(async () => writeConfig(server, 'config.yml', mistaken));
        expect(await enabled()).toBe('false');
        await expect(server).toHaveReceivedMessage(UNREADABLE);
        expect(readConfig(server, 'config.yml')).toBe(mistaken);
        writeConfig(server, 'config.yml', original);

        // A database that cannot be reached.
        await restart(async () => writeConfig(server, 'config.yml', edited(server, 'config.yml', { 'database.port': 1 })));
        expect(await enabled()).toBe('false');
        await expect(server).toHaveReceivedMessage(UNPREPARED);
        await expect(server).toHaveReceivedMessage('127.0.0.1:1.');

        // One that a newer version has migrated.
        await restart(async () => {
            writeConfig(server, 'config.yml', original);
            await sql(server, `INSERT INTO deportation_schema_version (version, description) VALUES (999, 'from the future')`);
        });
        expect(await enabled()).toBe('false');
        await expect(server).toHaveReceivedMessage(UNPREPARED);
        await expect(server).toHaveReceivedMessage('newer than the maximum supported version');

        // A configuration from before 2.0.
        const legacy = original.replace('database:\n', 'mysql:\n') + 'reminder:\n  ticks: 12000\n';
        await restart(async () => {
            await forget();
            writeConfig(server, 'config.yml', legacy);
        });
        expect(await enabled()).toBe('true');
        expect(readConfig(server, 'config.yml')).toBe(legacy);
        await expect(server).toHaveReceivedMessage('Using the legacy `mysql:` section');
        await expect(server).toHaveReceivedMessage('Using the legacy `reminder.ticks` value');
    } finally {
        // For whatever the runner still does on this server, which needs no restart.
        writeConfig(server, 'config.yml', original);
        await forget();
    }
});
