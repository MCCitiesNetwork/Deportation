// Each toggle is tested alone: with it on the action fails and is explained, with it off the same
// action works for the same deported player. The second half is what proves the first is not a bot
// that simply cannot do the thing.
import { Vec3 } from 'vec3';
import { test, expect, sleep, waitUntil, type PlayerWrapper, type TestContext } from '@plugwright/runner';
import {
    DENIAL, ELSEWHERE, NOTICED, attempt, block, blockAt, configure, deport, deportElsewhere, deportedFor, drops, hold, near,
    neverReceives, onlyRestrict, place, plot, pressDrop, probe, put, say, staff, state, text, undeport, uuidOf,
    type At, type Server,
} from '../support/deportation.js';

/** An entity the test made. */
interface Made { id: number; uuid: string }

interface Case {
    toggle: string;
    name: string;
    /** The denial, or null for a restriction that says nothing. */
    message: string | null;
    setup?: (server: Server, player: PlayerWrapper, at: At) => Promise<Made | void>;
    act: (server: Server, player: PlayerWrapper, at: At, made: Made) => Promise<unknown>;
    /** Whether the action took effect on the server. */
    worked: (server: Server, player: PlayerWrapper, at: At, made: Made) => Promise<boolean>;
}

const INTERACT = text('cannot-interact');
const INVENTORY = text('cannot-use-inventory');

/** On the west side of the block at `near`. */
const westOfNear = (at: At): At => ({ ...at, x: at.x + 1 });
const powered = async (server: Server, at: At) =>
    (await probe(server, 'block-data', ...place(at))).includes('powered=true');
// The server can send an entity again after it is made, so the bot may briefly not have it.
const seen = (player: PlayerWrapper, made: Made) => player.bot.entities[made.id];
const entityOf = async (player: PlayerWrapper, made: Made) => {
    await waitUntil(() => seen(player, made) !== undefined, { message: 'the bot does not see the entity' });
    return seen(player, made);
};
const summon = async (server: Server, player: PlayerWrapper, at: At, type: string): Promise<Made> => {
    const made: Made = JSON.parse(await probe(server, 'summon', ...place({ ...at, x: at.x + 0.5, z: at.z + 0.5 }), type));
    await entityOf(player, made);
    return made;
};
const entity = async (server: Server, made: Made) => JSON.parse(await probe(server, 'entity', made.uuid));
/** Drops an item at the feet of somebody who stands there. */
const dropAt = (server: Server, at: At, item: string) =>
    probe(server, 'drop', ...place({ x: at.x + 0.5, y: at.y + 0.2, z: at.z + 0.5 }), item);
const items = async (server: Server, player: PlayerWrapper) => (await state(server, player)).items.filter(Boolean);

const CASES: Case[] = [
    {
        toggle: 'block-break', name: 'breaking a block', message: text('cannot-break-blocks'),
        setup: (server, player, at) => put(server, player, near(at), 'slime_block'),
        act: (_, player, at) => attempt(player, player.bot.dig(blockAt(player, near(at)), true)),
        worked: async (server, _, at) => await block(server, near(at)) === 'air',
    },
    {
        toggle: 'block-place', name: 'placing a block', message: text('cannot-place-blocks'),
        setup: (_, player) => hold(player, 'stone'),
        act: (_, player, at) => attempt(player, player.bot.placeBlock(blockAt(player, { ...near(at), y: at.y - 1 }), new Vec3(0, 1, 0))),
        worked: async (server, _, at) => await block(server, near(at)) === 'stone',
    },
    {
        toggle: 'interact', name: 'pulling a lever', message: INTERACT,
        setup: async (server, player, at) => {
            await put(server, player, near(at), 'stone');
            await put(server, player, westOfNear(at), 'lever[face=wall,facing=west]');
        },
        act: (_, player, at) => attempt(player, player.bot.activateBlock(blockAt(player, westOfNear(at)))),
        worked: (server, _, at) => powered(server, westOfNear(at)),
    },
    {
        toggle: 'interact', name: 'stepping on a pressure plate', message: null,
        setup: (server, player, at) => put(server, player, near(at), 'stone_pressure_plate'),
        act: async (_, player, at) => {
            await player.bot.lookAt(new Vec3(at.x + 2.5, at.y + 1.6, at.z + 0.5), true);
            player.bot.setControlState('forward', true);
            await waitUntil(() => player.bot.entity.position.x > at.x + 2.3, { timeout: 5000 }).catch(() => {});
            player.bot.setControlState('forward', false);
        },
        worked: (server, _, at) => powered(server, near(at)),
    },
    {
        toggle: 'interact', name: 'throwing a snowball from the off hand', message: INTERACT,
        setup: (_, player) => hold(player, 'snowball', 'off-hand'),
        act: async (_, player) => player.bot.activateItem(true),
        worked: async (server, player) => !(await items(server, player)).some(i => i!.startsWith('snowball')),
    },
    {
        toggle: 'interact', name: 'taking an armour stand\'s helmet', message: INTERACT,
        setup: async (server, player, at) => {
            const made = await summon(server, player, near(at), 'armor_stand');
            await probe(server, 'equip', made.uuid, 'diamond_helmet');
            return made;
        },
        act: async (_, player, _at, made) => {
            const stand = await entityOf(player, made);
            return attempt(player, player.bot.activateEntityAt(stand, stand.position.offset(0, 1.7, 0)));
        },
        worked: async (server, _, _at, made) => !(await entity(server, made)).helmet,
    },
    {
        toggle: 'interact', name: 'turning an item in a frame', message: INTERACT,
        setup: async (server, player, at) => {
            await put(server, player, near(at), 'stone');
            const made = await summon(server, player, westOfNear(at), 'item_frame');
            await probe(server, 'frame', made.uuid, 'diamond');
            return made;
        },
        act: async (_, player, _at, made) => attempt(player, player.bot.activateEntity(await entityOf(player, made))),
        worked: async (server, _, _at, made) => (await entity(server, made)).rotation !== 'NONE',
    },
    {
        toggle: 'interact', name: 'breaking a painting', message: INTERACT,
        setup: async (server, player, at) => {
            await put(server, player, near(at), 'stone');
            return summon(server, player, westOfNear(at), 'painting');
        },
        act: async (_, player, _at, made) => player.bot.attack(await entityOf(player, made)),
        worked: async (server, _, _at, made) => !(await entity(server, made)).alive,
    },
    {
        toggle: 'interact', name: 'hitting a mob', message: INTERACT,
        setup: (server, player, at) => summon(server, player, near(at), 'cow'),
        act: async (_, player, _at, made) => player.bot.attack(await entityOf(player, made)),
        worked: async (server, _, _at, made) => (await entity(server, made)).health < 10,
    },
    {
        toggle: 'interact', name: 'riding a minecart', message: INTERACT,
        setup: (server, player, at) => summon(server, player, near(at), 'minecart'),
        act: async (_, player, _at, made) => player.bot.mount(await entityOf(player, made)),
        worked: async (server, player) => (await state(server, player)).vehicle === 'MINECART',
    },
    {
        toggle: 'interact', name: 'breaking a minecart', message: INTERACT,
        setup: (server, player, at) => summon(server, player, near(at), 'minecart'),
        act: async (_, player, _at, made) => {
            for (let hit = 0; hit < 8 && seen(player, made); hit++) {
                player.bot.attack(seen(player, made));
                await sleep(250);
            }
        },
        worked: async (server, _, _at, made) => !(await entity(server, made)).alive,
    },
    {
        toggle: 'inventory', name: 'opening a chest', message: INVENTORY,
        setup: (server, player, at) => put(server, player, near(at), 'chest'),
        act: (_, player, at) => attempt(player, player.bot.openContainer(blockAt(player, near(at)))),
        worked: async (server, player) => (await state(server, player)).openInventory === 'CHEST',
    },
    {
        toggle: 'inventory', name: 'moving an item in their own inventory', message: INVENTORY,
        setup: (_, player) => player.giveItem('stone', 1),
        act: (_, player) => attempt(player, player.bot.clickWindow(player.bot.inventory.items()[0].slot, 0, 0)),
        worked: async (server, player) => (await state(server, player)).cursor === 'stone 1',
    },
    {
        toggle: 'item-pickup', name: 'picking up an item', message: text('cannot-pickup-items'),
        act: (server, _, at) => dropAt(server, at, 'emerald'),
        worked: async (server, player) => (await items(server, player)).includes('emerald 1'),
    },
    {
        toggle: 'item-drop', name: 'dropping an item', message: text('cannot-drop-items'),
        setup: (_, player) => player.giveItem('gold_ingot', 1),
        act: (_, player) => attempt(player, player.bot.tossStack(player.bot.inventory.items()[0])),
        worked: async (server, _, at) => (await drops(server, at)).includes('gold_ingot'),
    },
    {
        toggle: 'item-drop', name: 'pressing the drop key', message: text('cannot-drop-items'),
        setup: (_, player) => hold(player, 'gold_ingot'),
        act: async (_, player) => pressDrop(player),
        worked: async (server, _, at) => (await drops(server, at)).includes('gold_ingot'),
    },
    {
        toggle: 'sign-editing', name: 'writing on a sign', message: text('cannot-edit-signs'),
        setup: (server, player, at) => put(server, player, near(at), 'oak_sign'),
        act: async (server, player, at) => {
            await probe(server, 'open-sign', player.username, ...place(near(at)));
            player.bot.updateSign(blockAt(player, near(at)), 'help me');
        },
        worked: async (server, _, at) => JSON.parse(await probe(server, 'sign', ...place(near(at))))[0] === 'help me',
    },
    {
        toggle: 'book-editing', name: 'writing in a book', message: text('cannot-edit-books'),
        setup: (_, player) => hold(player, 'writable_book'),
        act: (_, player) => attempt(player, player.bot.writeBook(36 + player.bot.quickBarSlot, ['help me'])),
        worked: async (server, player) => (await state(server, player)).book === '[help me]',
    },
    {
        toggle: 'damage-immunity', name: 'taking damage', message: null,
        act: (server, player) => probe(server, 'damage', player.username, 4),
        worked: async (server, player) => (await state(server, player)).health < 20,
    },
];

async function prepare(ctx: TestContext, scenario: Case, enabled: boolean): Promise<{ at: At; made: Made }> {
    const { player, server } = ctx;
    const admin = await staff(ctx);
    await configure(ctx, admin, onlyRestrict(...(enabled ? [scenario.toggle] : [])));
    const at = await plot(server, player);
    // Set up while the player is still free, so a restriction cannot spoil the preparation.
    const made = await scenario.setup?.(server, player, at) ?? { id: -1, uuid: '' };
    await deport(admin, player.username);
    await expect(player).toHaveReceivedMessage(deportedFor('griefing'));
    player.clearMessages();
    return { at, made };
}

for (const scenario of CASES) {
    test(`restrictions: ${scenario.toggle} on stops ${scenario.name}`, { timeout: 60000 }, async ctx => {
        const { at, made } = await prepare(ctx, scenario, true);
        await scenario.act(ctx.server, ctx.player, at, made);
        if (scenario.message) await expect(ctx.player).toHaveReceivedMessage(scenario.message);
        else await neverReceives(ctx.player, DENIAL, 500);
        expect(await scenario.worked(ctx.server, ctx.player, at, made)).toBe(false);
    });

    test(`restrictions: ${scenario.toggle} off allows ${scenario.name}`, { timeout: 60000 }, async ctx => {
        const { at, made } = await prepare(ctx, scenario, false);
        await scenario.act(ctx.server, ctx.player, at, made);
        await waitUntil(() => scenario.worked(ctx.server, ctx.player, at, made), { message: `${scenario.name} had no effect` });
        await neverReceives(ctx.player, DENIAL, 0);
    });
}

for (const enabled of [true, false]) {
    test(`restrictions: chat ${enabled ? 'on silences' : 'off leaves'} a player LibertyBans would let talk`, { timeout: 60000 }, async ctx => {
        const { player, server } = ctx;
        const admin = await staff(ctx);
        await configure(ctx, admin, onlyRestrict(...(enabled ? ['chat'] : [])));
        // Made elsewhere, because it then has no mute here that could do the silencing instead.
        await deportElsewhere(ctx, await uuidOf(server, player), player.username);
        await expect(player).toHaveReceivedMessage(deportedFor(ELSEWHERE), NOTICED);
        admin.clearMessages();
        await say(player, 'can anyone hear me');
        if (enabled) {
            await expect(player).toHaveReceivedMessage(text('cannot-chat'));
            await neverReceives(admin, 'can anyone hear me', 500);
        } else {
            await expect(admin).toHaveReceivedMessage('can anyone hear me');
        }
    });
}

test('restrictions: a fully deported player cannot be heard', async ctx => {
    const admin = await staff(ctx);
    await deport(admin, ctx.player.username);
    admin.clearMessages();
    await say(ctx.player, 'can anyone hear me');
    await neverReceives(admin, 'can anyone hear me');
});

test('restrictions: a released player can talk at once', { timeout: 60000 }, async ctx => {
    const admin = await staff(ctx);
    // Silent throughout, which is when LibertyBans could keep applying a mute that has been undone.
    await deport(admin, ctx.player.username);
    await undeport(admin, ctx.player.username);
    admin.clearMessages();
    await say(ctx.player, 'thank you all');
    await expect(admin).toHaveReceivedMessage('thank you all');
});

test('restrictions: commands on allows only the listed names', { timeout: 60000 }, async ctx => {
    const { player } = ctx;
    const admin = await staff(ctx);
    const denied = text('cannot-use-commands');
    await configure(ctx, admin, { ...onlyRestrict('commands'), 'allowed-commands': ['/help', 'Trigger'] });
    await deport(admin, player.username);

    // The allowed ones go first. A refusal is explained once in three seconds, so after one had been
    // sent, a command refused by mistake would look allowed.
    for (const line of ['/help', '/HELP', '/minecraft:help', '/trigger nothing']) {
        await say(player, line);
        await neverReceives(player, denied, 400);
    }
    // None of these is on LibertyBans' own list of commands a muted player may not use.
    for (const [index, line] of ['/minecraft:teammsg hi', '/helpop x', '/teammsg help'].entries()) {
        // Every connection gets its first explanation at once.
        if (index > 0) await player.rejoin();
        await say(player, line);
        await expect(player).toHaveReceivedMessage(denied);
    }
});

test('restrictions: commands off allows all', async ctx => {
    const admin = await staff(ctx);
    await configure(ctx, admin, onlyRestrict());
    await deport(admin, ctx.player.username);
    await say(ctx.player, '/minecraft:teammsg hi');
    await expect(ctx.player).toHaveReceivedMessage(/on a team|teammsg\.failed/i);
});

test('restrictions: a burst of denials is explained once', async ctx => {
    const { player, server } = ctx;
    const admin = await staff(ctx);
    await configure(ctx, admin, onlyRestrict('item-pickup'));
    const at = await plot(server, player);
    await deport(admin, player.username);
    player.clearMessages();
    for (const item of ['emerald', 'diamond', 'stone', 'dirt']) {
        await dropAt(server, at, item);
    }
    await sleep(1500);
    expect(player.messageBuffer.slice().filter(m => m.includes(text('cannot-pickup-items')))).toHaveLength(1);
});

test('restrictions: somebody who is not deported is not restricted', async ctx => {
    const { player, server } = ctx;
    const at = await plot(server, player);
    await put(server, player, near(at), 'slime_block');
    await player.bot.dig(blockAt(player, near(at)), true);
    await expect.poll(() => block(server, near(at))).toBe('air');
});

test('restrictions: no event of this server\'s API goes around them', async ({ server }) => {
    expect(await probe(server, 'missed-events')).toBe('[]');
});
