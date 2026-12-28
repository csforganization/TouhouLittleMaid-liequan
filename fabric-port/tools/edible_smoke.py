"""Dedicated server: measure placement races, cakes, stale target memories and restart."""
import re
import shutil

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify


def inspect(work):
    errors = []
    for phase in ('start', 'reload'):
        text = (work / (phase + '.log')).read_text()
        require('TLM_CAKE done=' + phase in text, 'Incomplete ' + phase)
        if phase == 'start':
            actions = re.findall(r'TLM_ACTION id=(\d+) target=(\w+) walk=(\w+)', text)
            require('TLM_PROBE duplicate bite blocked' in text and 'TLM_CAKE done=retry' in text, 'Same-tick or retry check missing')
            require([int(a[0]) for a in actions] == [1, 2, 3, 4, 5, 10, 6, 11, 7, 8, 7], 'Incomplete actions')
            errors.extend('stale-' + i for i, target, walk in actions if (target, walk) != ('false', 'false'))
        audit = 'retry' if phase == 'start' else phase
        sites = re.findall('TLM_SITE phase=' + audit + r' id=(\d+) block=Block\{minecraft:(\w+)\} bites=(-?\d+) above=Block\{minecraft:(\w+)\}', text)
        require([int(s[0]) for s in sites] == list(range(1, 9)), 'Incomplete sites')
        for i, block, bites, above in sites:
            expected = ('air', 'cake', 'air', 'stone', 'air', 'cake', 'air', 'cake', 'air')[int(i)]
            if block != expected or above != 'air' or int(bites) != (2 if i == '7' else 0 if expected == 'cake' else -1):
                errors.append(phase + '-site-' + i)
        stock = re.findall('TLM_STOCK phase=' + audit + r' id=(\d+) cakes=(\d+) points=(\d+) ready=(true|false)', text)
        require([int(s[0]) for s in stock] == list(range(1, 12)), 'Incomplete inventories')
        for i, cakes, points, ready in stock:
            if int(cakes) != int(int(i) in (2, 3, 4, 10)):
                errors.append(phase + '-inventory-' + i)
            credited = i in ('6', '7')
            require(int(points) == int(credited) and (ready == 'false') == credited, 'Bad credit ' + i)
    print('Edible: 8 sites, 11 maids, 11 actions + restart. Differences:', errors)
    require(not errors, 'Edible placement or target mismatch')
    print('PASS: collision, stale stand, occupied target, two races, cooldown and restart')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'EdibleProbe', server_side=True, entrypoint='little_maid_extension')
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/edible-probe.jar')
    for phase in ('start', 'reload'):
        with server(work, cp, phase, port) as game:
            if phase == 'start':
                game.command('forceload add 0 0 15 15', 'to be force loaded')
            prepare_entity_chunk(game)
            if phase == 'start':
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
            result = game.command('tlm_edible_' + phase, r'TLM_CAKE (done|failed)=\w+|Unexpected error|Command failed')
            require(result[1] == 'done', f'{phase} failed: {game.log}')
            if phase == 'start':
                game.command('tick sprint 10', 'Sprint completed')
                retry = game.command('tlm_edible_retry', r'TLM_CAKE (done|failed)=retry|Unexpected error|Command failed')
                require(retry[1] == 'done', f'Second bite failed: {game.log}')
    inspect(work)


if __name__ == '__main__':
    run()
