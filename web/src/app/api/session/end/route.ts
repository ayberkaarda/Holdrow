import { NextResponse, type NextRequest } from 'next/server';
import { isSameOrigin } from '@/server/origin';
import { sessionCookie } from '@/server/session';

export function POST(request: NextRequest): NextResponse {
  if (!isSameOrigin(request.headers)) {
    return new NextResponse('This request does not come from the shop.', { status: 403 });
  }
  const response = new NextResponse(null, { status: 303, headers: { location: '/' } });
  response.cookies.set(sessionCookie(request, '', 0));
  return response;
}
