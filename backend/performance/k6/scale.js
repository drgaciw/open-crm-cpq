import http from 'k6/http';
import { check, sleep } from 'k6';

export const options = {
  vus: 5, duration: '20s',
  thresholds: { checks: ['rate==1'], http_req_failed: ['rate==0'], http_req_duration: ['p(95)<100'] },
};
const entities = ['organizations', 'contacts', 'leads', 'deals'];
export default function () {
  const entity = entities[(__VU + __ITER) % entities.length];
  const response = http.get('http://crm:8081/api/v1/' + entity + '?page=0&size=20&sort=id,asc');
  check(response, {
    'returns twenty persisted records': r => r.status === 200 && r.json().data?.length === 20 && r.json().data[0].id > 0,
  });
  sleep(0.3);
}
