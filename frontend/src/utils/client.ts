import axios from 'axios';
import type { ResponseError } from 'luna';

export const baseURL = '/rest/plugin/ru.slie.luna.plugins.telegram';

const axiosClient = axios.create({ baseURL });

axiosClient.interceptors.response.use(
  (response) => response,
  (error) => {
    if (axios.isAxiosError<ResponseError>(error) && error.response) {
      return Promise.reject(error.response);
    }
    return Promise.reject({
      status: error.status,
      reason: error.statusText,
    } as ResponseError);
  },
);

export const client = axiosClient;
