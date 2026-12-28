"""Exercise six full-power altar recipes at three actual player limits and the independent recall payment."""
import argparse
import tomllib

from pack_fixture import require, run_probe


def activate(game):
    game.command("place template touhou_little_maid:altar_south 4 80 4", "Loaded template")


def verify_limit(game):
    config = game.cwd / "config/touhoulittlemaid-liequan-server.toml"
    with config.open("rb") as stream:
        require(tomllib.load(stream)["PlayerPowerLimit"] == 7.25, "Unexpected limit on disk")
    require("Cannot share the server config reload lock" not in game.log.read_text(), "Reload lock unavailable")
    print("PASS saved global P limit 7.25 and shared config reload lock")


def restart(game):
    check = game.command("tlm_read_cost", r"TLM_PROBE (PASS|FAIL).*")
    require(check[1] == "PASS", check[0])
    verify_limit(game)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--minimal", action="store_true", help="Only install the kitchen mod required for the chef hat")
    args = parser.parse_args()
    run_probe("AltarDomainProbe", "tlm_full_cost", before=activate, actions=verify_limit, restart=restart,
              sample=not args.minimal, optional=("kaleidoscope_cookery-",) if args.minimal else ())
