"""Exercise work, automation, containers and the six-pillar recipes with and without optional mods."""
from pack_fixture import run_probe


if __name__ == '__main__':
    for sample in (False, True):
        run_probe('AutomationProbe', 'tlm_auto', sample=sample)
