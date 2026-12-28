"""Compare Forge translations with the single built Fabric JAR, without launching a client.

Run from the checkout root: python3 -B fabric-port/tools/compare_locales.py
Checks coverage and argument positions, not wording, fallback rendering or font support.
"""

from collections import Counter
import json
import re
from zipfile import ZipFile

from compare_recipes import BED_COLORS
from verify_jar import FORGE_ROOT, LOCALES, MOD_ID, ROOT, require, verify


LANG = f'assets/{MOD_ID}/lang/'
CATEGORY = f'key.category.{MOD_ID}'
BED = f'block.{MOD_ID}.maid_bed'
BACKUP = f'message.{MOD_ID}.maid_backup.file.success'
BOOK = f'patchouli.{MOD_ID}.book.entries.maid.other_backpack.'
EXCLUDED = {BOOK + 'name', BOOK + 'pages.0.text'}
VANILLA = f'config.{MOD_ID}.vanilla'
RETIRED = {VANILLA} | {
    f'{VANILLA}.replace_{key}{suffix}'
    for key in ('slime_model', 'xp_texture', 'totem_texture', 'xp_bottle_texture')
    for suffix in ('', '.tooltip')
} | {f'patchouli.{MOD_ID}.book.entries.overview.vanilla_change.{part}'
     for part in ('name', 'pages.0.text', 'pages.1.text')}


def decode(data, name):
    def unique(rows):
        result = {}
        for key, value in rows:
            require(key not in result, f'{name}: duplicate key {key}')
            require(isinstance(value, str), f'{name}: non-string {key}')
            result[key] = value
        return result

    result = json.loads(data, object_pairs_hook=unique)
    require(isinstance(result, dict) and result, f'{name}: expected a nonempty translation map')
    return result


def positions(value):
    # net.minecraft.locale.Language converts numeric formats before TranslatableContents.
    normalized = re.sub(r'%(\d+\$)?[\d.]*[df]', r'%\1s', value)
    implicit = 0
    indexes = []
    for match in re.finditer(r'%%|%(?:(\d+)\$)?s', normalized):
        if match[0] == '%%':
            continue
        if match[1] is None:
            implicit += 1
            indexes.append(implicit)
        else:
            indexes.append(int(match[1]))
    return sorted(indexes)


def compare(locale, original, current, issues):
    counts = Counter()
    if remaining := RETIRED.intersection(current):
        issues.append(f'{locale}: retired vanilla replacements: {sorted(remaining)}')
    for key, old in original.items():
        if key in RETIRED:
            counts['retired vanilla replacements'] += 1
            continue
        if key in EXCLUDED:
            counts['book'] += 1
            continue
        if not old.strip():
            counts['empty source'] += 1
            continue
        if key == BED:
            expected = [f'item.{MOD_ID}.{color}_maid_bed' for color in BED_COLORS]
            counts['split'] += 1
            labels = [current.get(k, '').strip() for k in expected]
            if all(labels) and len(set(labels)) != len(expected):
                issues.append(f'{locale}: bed colors are indistinguishable')
        elif key == CATEGORY:
            expected = [CATEGORY + '.main']
            counts['renamed'] += 1
        else:
            expected = [key]
            counts['same key'] += 1
        for mapped in expected:
            value = current.get(mapped, '')
            if not value.strip():
                issues.append(f'{locale}: missing or blank {mapped}')
                continue
            # BackupCommand passes the file name in the success notification.
            args = [1] if key == BACKUP else positions(old)
            if positions(value) != args:
                issues.append(f'{locale}: argument mismatch {mapped}: {value!r}, expected {args}')
    require(counts.total() == len(original), f'{locale}: unclassified source keys')
    return counts


def main():
    artifact = verify()
    upstream = FORGE_ROOT / 'src/main/resources' / LANG
    files = [upstream / (name + '.json') for name in LOCALES]
    totals = Counter()
    locales = {}
    issues = []
    with ZipFile(artifact) as jar:
        for path in files:
            old = decode(path.read_bytes(), str(path))
            current = decode(jar.read(LANG + path.name), path.name)
            counts = compare(path.stem, old, current, issues)
            totals.update(counts)
            locales[path.stem] = current
            print(path.stem, 'Forge', len(old), 'Fabric', len(current), dict(counts))
    en, zh = locales['en_us'], locales['zh_cn']
    require(en.keys() == zh.keys(), f'English/Chinese key difference: {sorted(en.keys() ^ zh.keys())}')
    for key, value in en.items():
        require(value.strip() and zh[key].strip() and positions(value) == positions(zh[key]),
                f'English/Chinese empty value or argument mismatch: {key}')
    # OP fields and previews are added by Liequan. The old locale maps cannot catch a missing translation here.
    panel = {key for key in en if key.startswith(f'panel.{MOD_ID}.')}
    for name, translations in locales.items():
        keys = {key for key in translations if key.startswith(f'panel.{MOD_ID}.')}
        if keys != panel:
            issues.append(f'{name}: inconsistent panel translations: {sorted(keys ^ panel)}')
        for key, value in translations.items():
            if not value.strip() or key in en and positions(value) != positions(en[key]):
                issues.append(f'{name}: blank value or inconsistent arguments: {key} {value!r}')
    print(f'{len(files)} Forge locales, {totals.total()} source entries: {dict(totals)}; '
          f'{len(en)} shared en_us/zh_cn keys, {len(panel)} shared panel keys.')
    for issue in issues:
        print('FAIL:', issue)
    require(not issues, f'{len(issues)} locale mapping issues')
    print('PASS: mapped source keys and argument positions')


if __name__ == '__main__':
    main()
