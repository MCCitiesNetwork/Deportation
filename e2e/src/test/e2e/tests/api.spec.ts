// What another plugin sees through DeportationApi, looked up in Bukkit's services manager like any plugin would.
import { test, expect } from '@plugwright/runner';
import { amend, deport, probe, staff, undeport, uuidOf } from '../support/deportation.js';

const api = async (server: Parameters<typeof probe>[0], uuid: string) => JSON.parse(await probe(server, 'api', uuid));

test('api: a deportation, its change to permanent and its end, asked off the main thread', async ctx => {
    const { player, server } = ctx;
    const mod = await staff(ctx);
    const uuid = await uuidOf(server, player);
    expect(await api(server, uuid)).toEqual({ deported: false });

    await deport(mod, player.username, { reason: 'griefing', time: '1h' });
    const timed = await api(server, uuid);
    expect(timed).toMatchObject({ deported: true, playerName: player.username, reason: 'griefing', permanent: false });
    expect(Date.parse(timed.releaseAt) - Date.now()).toBeGreaterThan(59 * 60 * 1000);

    await amend(mod, player.username, { reason: 'worse' });
    expect(await api(server, uuid)).toMatchObject({ deported: true, reason: 'worse', permanent: true });

    await undeport(mod, player.username);
    expect(await api(server, uuid)).toEqual({ deported: false });
});
