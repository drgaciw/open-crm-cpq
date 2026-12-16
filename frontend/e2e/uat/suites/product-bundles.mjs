import { list } from '../specs/product-bundles.mjs';
import { runShell } from '../runners/shell.mjs';
import { runFieldContract } from '../runners/fieldContract.mjs';
import { runBundleEdits } from '../workflows/bundle-edits.mjs';

export default {
  id: list.id,
  backend: list.backend,
  async run(ctx) {
    if (!await runShell(ctx, list)) return;
    for (const form of list.forms) await runFieldContract(ctx, list, form);
    await runBundleEdits(ctx);
  },
};
