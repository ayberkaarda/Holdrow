/** Reads a body, but gives up when it is longer than anything that a page of ours sends. */
export async function readBody(request: Request, longest: number): Promise<string | null> {
  if (!request.body) {
    return '';
  }
  const chunks: Uint8Array[] = [];
  let length = 0;
  for await (const chunk of request.body as unknown as AsyncIterable<Uint8Array>) {
    length += chunk.byteLength;
    if (length > longest) {
      return null;
    }
    chunks.push(chunk);
  }
  return Buffer.concat(chunks).toString('utf8');
}
