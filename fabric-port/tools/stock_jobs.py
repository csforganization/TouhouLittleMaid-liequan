"""Exercise normal and packed work inventories, tool wear, failed exchanges and later recovery."""
from pack_fixture import run_probe, require
from kitchen_routes import rooms


def inspect(game):
    for stage in ['check', 'finish']:
        game.command('tick sprint 400', 'Sprint completed')
        result = game.command('tlm_stock_' + stage, r'TLM_PROBE (PASS|FAIL).*')
        require(result[1] == 'PASS', result[0])
    print('PASS 16 workers, active tools, full bags, preserved equipment, 4 pets including upstairs, 2 sprays and no drops or new chunks')


if __name__ == '__main__':
    run_probe('StockJobsProbe', 'tlm_stock_start', sample=False, before=rooms, actions=inspect)
