import os from "node:os";
import fs from "node:fs";
import process from "node:process";
import { getSafeChunks } from "./lib/safe_chunks.js";

async function main(args) {
    const measurementsTxtPath = args[0];
    if (!measurementsTxtPath || !fs.existsSync(measurementsTxtPath)) {
        console.error("Require valid file: measurementsTxtPath");
        return;
    }

    const parallelism = os.availableParallelism();
    const chunks = getSafeChunks(measurementsTxtPath, parallelism);

    // TODO
}

await main(process.argv.slice(2));
