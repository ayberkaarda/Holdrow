export async function register(): Promise<void> {
  if (process.env['NEXT_RUNTIME'] === 'nodejs') {
    const { noteAddresses } = await import('./server/address');
    noteAddresses();
  }
}
