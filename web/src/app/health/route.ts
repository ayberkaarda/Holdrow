export const dynamic = 'force-static';

/** Whether this server answers. Says nothing about the service behind it. */
export function GET(): Response {
  return new Response('UP');
}
