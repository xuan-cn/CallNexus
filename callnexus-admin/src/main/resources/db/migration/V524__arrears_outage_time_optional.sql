-- Ƿ��ͣˮ��״̬��Ч��ACTIVE ֱ���ɷѺ�ͨˮ��
-- start_time / end_time �������ۣ�ͨˮʱд�� end_time

ALTER TABLE cc_water_arrears_outage
  MODIFY COLUMN start_time DATETIME NULL COMMENT '��������ʱ�䣨���ۣ�',
  MODIFY COLUMN end_time DATETIME NULL COMMENT 'ͨˮʱ�䣨���ۣ�';
