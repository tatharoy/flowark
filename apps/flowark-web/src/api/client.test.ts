import { describe, expect, it } from 'vitest';
import { ApiError, api, buildQuery } from './client';
import { mockApi } from '../test/helpers';

describe('buildQuery', () => {
  it('shouldSkipEmptyValuesAndRepeatArrays', () => {
    expect(buildQuery({ a: 1, b: '', c: undefined, d: null, e: [1, 2], f: false })).toBe('?a=1&e=1&e=2&f=false');
  });

  it('shouldReturnEmptyStringWithoutParams', () => {
    expect(buildQuery()).toBe('');
    expect(buildQuery({ a: undefined })).toBe('');
  });
});

describe('api client', () => {
  it('shouldSendJsonBodyAndParseResponse', async () => {
    const { calls } = mockApi([['POST', /\/api\/v1\/things$/, { id: 1 }, 201]]);
    const result = await api.post<{ id: number }>('/things', { name: 'x' });
    expect(result).toEqual({ id: 1 });
    expect(calls[0].body).toEqual({ name: 'x' });
  });

  it('shouldPassStringBodyThrough', async () => {
    const { fn } = mockApi([['PUT', /configuration/, { valid: true }]]);
    await api.put('/configuration', '{"a":1}', { mode: 'merge' });
    const init = fn.mock.calls[0][1] as RequestInit;
    expect(init.body).toBe('{"a":1}');
    expect(String(fn.mock.calls[0][0])).toContain('?mode=merge');
  });

  it('shouldReturnUndefinedFor204', async () => {
    mockApi([['DELETE', /things\/1$/, undefined]]);
    await expect(api.del('/things/1')).resolves.toBeUndefined();
  });

  it('shouldThrowApiErrorWithEnvelopeDetails', async () => {
    mockApi([['POST', /things/, { status: 400, message: 'Validation failed', details: [{ field: 'name', message: 'must not be blank' }] }, 400]]);
    const error = await api.post('/things', {}).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect((error as ApiError).status).toBe(400);
    expect((error as ApiError).details).toEqual([{ field: 'name', message: 'must not be blank' }]);
    expect((error as ApiError).message).toBe('Validation failed');
  });

  it('shouldFallBackToGenericMessageWhenBodyIsNotJson', async () => {
    const fn = async () => new Response('Bad gateway', { status: 502 });
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    (globalThis as any).fetch = fn;
    await expect(api.get('/x')).rejects.toMatchObject({ status: 502, message: 'Request failed (502)' });
  });
});
