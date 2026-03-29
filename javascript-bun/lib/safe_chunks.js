import fs from "node:fs";

const CHAR_ORD_NEWLINE = 10;

function getSafeChunks(filePath, parallelism) {
    const stats = fs.statSync(filePath);
    const fileSize = stats.size;
    if (fileSize === 0) {
        return [];
    }

    const targetSize = Math.floor(fileSize / parallelism);

    const fd = fs.openSync(filePath, "r");
    const buffer = Buffer.alloc(4 * 1024);

    const chunks = [];

    let start = 0;
    while (start < fileSize) {
        let end = start + targetSize;
        if (end < fileSize) {
            let pos = end;
            let bytesRead = fs.readSync(fd, buffer, 0, buffer.length, pos);
            let i = 0;
            while (i < bytesRead && buffer[i] !== CHAR_ORD_NEWLINE) {
                i++;
                pos++;
            }
            if (i < bytesRead) {
                end = pos + 1;
            }
        } else if (fileSize < end) {
            end = BigInt(fileSize);
        }

        chunks.push([start, end]);
        start = end;
    }

    fs.closeSync(fd);
    return chunks;
}

export { getSafeChunks };
