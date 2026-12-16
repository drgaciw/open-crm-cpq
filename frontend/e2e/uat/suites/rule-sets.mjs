import { library, list } from '../specs/rule-sets.mjs';
import { runShell } from '../runners/shell.mjs';
import { runFieldContract } from '../runners/fieldContract.mjs';

export default {
  id: list.id,
  backend: list.backend,
  async run(ctx) {
    await runShell(ctx, library);
    if (!await runShell(ctx, list)) return;
    for (const form of list.forms) await runFieldContract(ctx, list, form);
  },
};
