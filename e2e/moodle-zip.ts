import {randomBytes} from 'node:crypto';
import {crc32, deflateSync} from 'node:zlib';

/**
 * Builds a Moodle book export with one page and one picture of roughly the given size. Made up on the
 * spot so that no multi-megabyte file has to live in the repository.
 */
export function moodleZipWithPicture(title: string, pictureBytes: number): Buffer {
  const manifest = `<?xml version="1.0" encoding="UTF-8"?>
<manifest><organizations><organization><title>${title}</title>
<item identifier="I1" identifierref="R1"><title>${title}</title></item></organization></organizations>
<resources><resource identifier="R1" type="webcontent" xml:base="1/" href="index.html">
<file href="1/index.html"/><file href="1/picture.png"/></resource></resources></manifest>`;
  return zip([
    ['imsmanifest.xml', Buffer.from(manifest)],
    ['1/index.html', Buffer.from('<html><body><p>Obrázek</p><img src="picture.png" alt="Šum"></body></html>')],
    ['1/picture.png', noisePng(pictureBytes)],
  ]);
}

/** A valid PNG of random pixels, because noise is what neither PNG nor ZIP can make smaller. */
function noisePng(bytes: number): Buffer {
  const width = 1024;
  const height = Math.ceil(bytes / (width * 3 + 1));
  const rows = randomBytes(height * (width * 3 + 1));
  // Every row starts with its filter type; 0 means the pixels follow as they are.
  for (let y = 0; y < height; y++) rows[y * (width * 3 + 1)] = 0;

  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0);
  header.writeUInt32BE(height, 4);
  header.set([8, 2, 0, 0, 0], 8);

  const chunk = (type: string, data: Buffer) => {
    const body = Buffer.concat([Buffer.from(type), data]);
    return Buffer.concat([uint32(data.length, 'BE'), body, uint32(crc32(body), 'BE')]);
  };
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', header),
    chunk('IDAT', deflateSync(rows, {level: 0})),
    chunk('IEND', Buffer.alloc(0)),
  ]);
}

/** A ZIP that stores its entries uncompressed. */
function zip(entries: [string, Buffer][]): Buffer {
  const files: Buffer[] = [];
  const directory: Buffer[] = [];
  let offset = 0;
  for (const [name, data] of entries) {
    const nameBytes = Buffer.from(name);
    // Version needed, flags, method (0 = stored), time, date, checksum, sizes, name length, extra length.
    const common = Buffer.concat([
      uint16(20), uint16(0), uint16(0), uint16(0), uint16(0x21),
      uint32(crc32(data)), uint32(data.length), uint32(data.length), uint16(nameBytes.length), uint16(0),
    ]);
    const file = Buffer.concat([uint32(0x04034b50), common, nameBytes, data]);
    directory.push(Buffer.concat([
      uint32(0x02014b50), uint16(20), common, uint16(0), uint16(0), uint16(0), uint32(0), uint32(offset), nameBytes,
    ]));
    files.push(file);
    offset += file.length;
  }
  const directoryBytes = Buffer.concat(directory);
  return Buffer.concat([
    ...files, directoryBytes,
    uint32(0x06054b50), uint16(0), uint16(0), uint16(entries.length), uint16(entries.length),
    uint32(directoryBytes.length), uint32(offset), uint16(0),
  ]);
}

function uint16(value: number): Buffer {
  const buffer = Buffer.alloc(2);
  buffer.writeUInt16LE(value);
  return buffer;
}

function uint32(value: number, order: 'LE' | 'BE' = 'LE'): Buffer {
  const buffer = Buffer.alloc(4);
  if (order === 'BE') buffer.writeUInt32BE(value); else buffer.writeUInt32LE(value);
  return buffer;
}
