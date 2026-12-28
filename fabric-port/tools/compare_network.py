"""Check play registration directions, not wire compatibility, permissions or optional mod support."""

from collections import Counter
import re
import subprocess
from zipfile import ZipFile

from verify_jar import FORGE_ROOT, ROOT, require, verify

HANDLER = 'com/github/tartaricacid/touhoulittlemaid/network/NetworkHandler'
FORGE = FORGE_ROOT / 'src/main/java' / (HANDLER + '.java')
RENAMED = {'SyncCapability': 'SyncData', 'GomokuToClient': 'GomokuClient',
           'GomokuToServer': 'GomokuServer', 'SetScrollData': 'SetScroll'}
# The two Forge messages are specifically for the optional YSM integration.
YSM = {('C2S', 'YsmMaidModel'), ('S2C', 'SyncYsmMaidData')}
EXTRA = {('C2S', 'MaidBrowserAction'), ('S2C', 'MaidBrowser'),
         ('C2S', 'MaidNameFilter'), ('S2C', 'MaidNames'),
         ('C2S', 'ChefChoice'), ('S2C', 'ChefCatalog'), ('C2S', 'AdminEdit'), ('S2C', 'AdminSettings'),
         ('C2S', 'WirelessIOFilterSlot'), ('S2C', 'MaidDebug'), ('S2C', 'PlayMaidSoundAtPos'),
         ('S2C', 'AdvancedAddEntity'), ('S2C', 'TeleportItemParticle'), ('S2C', 'WorkHand')}


def forge_rows(source):
    # Only the explicit registerMessage form in the root Forge NetworkHandler is supported.
    active = re.sub(r'//[^\n]*|/\*.*?\*/', '', source, flags=re.S)
    rows = re.findall(r'CHANNEL\.registerMessage\(\s*(\d+),\s*(\w+)\.class,[^;]*?'
                      r'NetworkDirection\.PLAY_TO_(SERVER|CLIENT)\s*\)\s*\)\s*;', active)
    require(rows and len(rows) == active.count('CHANNEL.registerMessage'), 'Review Forge registration syntax')
    ids = [int(index) for index, _, _ in rows]
    require(len(set(ids)) == len(ids), 'Duplicate Forge message number')
    # 39, 42 and 43 are commented out in upstream 1.20; review any baseline change explicitly.
    require(set(ids) == set(range(59)) - {39, 42, 43}, 'Review changed Forge message numbers')
    return [('C2S' if side == 'SERVER' else 'S2C', name.removesuffix('Message')) for _, name, side in rows]


def disassemble(jar):
    return subprocess.check_output(['javap', '-J-Duser.language=en', '-v', '-p', '-classpath', str(jar),
                                    HANDLER.replace('/', '.')], text=True, timeout=30)


def registrations(code, files):
    # Read the compiled TYPE and STREAM_CODEC owners, not the possibly newer Fabric sources.
    def body(method):
        matches = re.findall(r'^  [^\n]* void ' + method + r'\([^\n]*\);\n(.*?)(?:\n\n|\n})', code, re.M | re.S)
        require(len(matches) == 1, 'Expected one javap body: ' + method)
        return matches[0]

    # Each invokedynamic receive call points to a LambdaMetafactory bootstrap. Verify the actual
    # argument type and context; a count or a matching TYPE list alone cannot detect swapped callbacks.
    blocks = re.split(r'^  (\d+): #', code.partition('\nBootstrapMethods:\n')[2], flags=re.M)
    bootstraps = dict(zip(blocks[1::2], blocks[2::2]))

    def callbacks(method, owners, peer):
        indices = re.findall(r'// InvokeDynamic #(\d+):receive:', body(method))
        require(len(indices) == len(owners), 'Wrong handler count in ' + method)
        for owner, index in zip(owners, indices):
            target = owner + '.handle'
            if owner.endswith('/MaidDebugPacket'):
                target = HANDLER + '.lambda$registerClientReceivers$0'
                require('DebugClientRenderEvent.receive:(L' + owner + ';)V' in body(re.escape(target.split('.')[-1])),
                        'Missing debug render dispatch')
            signature = f'REF_invokeStatic {target}:(L{owner};Lnet/fabricmc/fabric/api/{peer}PlayNetworking$Context;)V'
            require(signature in bootstraps.get(index, ''), f'Wrong callback for {owner} in {method}')

    root = body('registerPackets')
    found = {}
    for side, registry in [('C2S', 'serverboundPlay'), ('S2C', 'clientboundPlay')]:
        helper = 'register' + side + 'Packet'
        require(root.count('Method ' + helper + 's:()V') == 1, 'Missing or duplicate ' + side + ' setup')
        setup = body(helper)
        require(setup.count('PayloadTypeRegistry.' + registry + ':') == 1
                and setup.count('PayloadTypeRegistry.register:') == 1, 'Wrong registry for ' + side)
        if side == 'C2S':
            require(setup.count('ServerPlayNetworking.registerGlobalReceiver:') == 1, 'Missing server receiver')
        calls = body(helper + 's').split('Method ' + helper + ':')
        owners = []
        for call in calls[:-1]:
            fields = re.findall(r'// Field ([\w/$]+)\.(TYPE|STREAM_CODEC):', call)
            require(len(fields) == 2 and fields == [(fields[0][0], 'TYPE'), (fields[0][0], 'STREAM_CODEC')],
                    f'Unpaired {side} type/codec: {fields}')
            owner = fields[0][0]
            require(owner + '.class' in files, 'Missing payload class: ' + owner)
            owners.append(owner)
        require(owners and len(owners) == len(set(owners)) and '.TYPE:' not in calls[-1],
                'Empty, duplicate or incomplete registration: ' + side)
        found[side] = owners

    client = body('registerClientReceivers')
    receivers = re.findall(r'// Field ([\w/$]+)\.TYPE:', client)
    require(Counter(receivers) == Counter(found['S2C'])
            and client.count('ClientPlayNetworking.registerGlobalReceiver:') == len(receivers),
            'Client receiver list does not match registered S2C types')
    callbacks('registerC2SPackets', found['C2S'], 'networking/v1/Server')
    callbacks('registerClientReceivers', receivers, 'client/networking/v1/Client')
    return [(side, re.sub(r'(Package|Packet|Payload)$', '', owner.rsplit('/', 1)[1]))
            for side, owners in found.items() for owner in owners]


def compare(upstream, actual):
    require(YSM <= set(upstream), 'Review optional YSM registrations')
    mapped = [(side, RENAMED.get(name, name)) for side, name in upstream if (side, name) not in YSM]
    expected = Counter(mapped + sorted(EXTRA))
    require(len(expected) == len(mapped) + len(EXTRA), 'Ambiguous Forge mapping or extra payload')
    observed = Counter(actual)
    require(observed == expected, f'Missing: {expected - observed}; unexpected: {observed - expected}')
    return mapped


if __name__ == '__main__':
    artifact = verify()
    forge = forge_rows(FORGE.read_text())
    with ZipFile(artifact) as jar:
        fabric = registrations(disassemble(artifact), set(jar.namelist()))
    matched = compare(forge, fabric)
    for label, data in [('Forge', forge), ('Mapped', matched), ('Fabric', fabric)]:
        print(f'{label}: {len(data)}', dict(Counter(side for side, _ in data)))
    print('YSM not mapped:', sorted(YSM))
    print('Fabric additions:', sorted(EXTRA))
    print('PASS: static play registrations and typed callbacks only; no optional integration or gameplay checks.')
