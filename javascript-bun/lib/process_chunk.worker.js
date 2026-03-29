import worker_threads from "node:worker_threads";
import fs from "node:fs";

const { filePath, start, end } = worker_threads.workerData;

const fd = fs.openSync(filePath, "r");
const buffer = Buffer.alloc(64 * 1024);

const map = new Map();

// TODO

fs.closeSync(fd);

worker_threads.parentPort.postMessage(map);
