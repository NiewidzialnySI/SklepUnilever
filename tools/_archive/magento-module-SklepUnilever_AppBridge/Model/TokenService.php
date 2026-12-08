<?php
declare(strict_types=1);

namespace SklepUnilever\AppBridge\Model;

use Magento\Framework\App\ResourceConnection;
use Magento\Framework\Exception\LocalizedException;
use Magento\Framework\Stdlib\DateTime\DateTime;

/**
 * Jednorazowe tokeny transferu sesji PC → Magento.
 * Przechowujemy wyłącznie SHA-256(token).
 */
class TokenService
{
    public const TTL_SECONDS = 180;
    private const TABLE = 'sklepunilever_appbridge_token';

    public function __construct(
        private readonly ResourceConnection $resource,
        private readonly DateTime $dateTime
    ) {
    }

    /**
     * @return array{token:string, expiresAt:int}
     */
    public function issue(int $customerId, ?string $pcSessionId = null): array
    {
        if ($customerId <= 0) {
            throw new LocalizedException(__('Brak zalogowanego klienta.'));
        }

        $raw = bin2hex(random_bytes(32));
        $hash = hash('sha256', $raw);
        $expiresAt = $this->dateTime->gmtTimestamp() + self::TTL_SECONDS;

        $conn = $this->resource->getConnection();
        $conn->insert(
            $this->resource->getTableName(self::TABLE),
            [
                'token_hash' => $hash,
                'customer_id' => $customerId,
                'pc_session_id' => $pcSessionId !== null && $pcSessionId !== ''
                    ? substr($pcSessionId, 0, 64)
                    : null,
                'expires_at' => $this->dateTime->gmtDate(null, $expiresAt),
                'created_at' => $this->dateTime->gmtDate(),
                'consumed_at' => null,
            ]
        );

        return [
            'token' => $raw,
            'expiresAt' => $expiresAt,
        ];
    }

    /**
     * Atomowe zużycie: zwraca customer_id albo null.
     */
    public function consume(string $rawToken): ?int
    {
        $rawToken = trim($rawToken);
        if ($rawToken === '' || strlen($rawToken) < 32) {
            return null;
        }

        $hash = hash('sha256', $rawToken);
        $conn = $this->resource->getConnection();
        $table = $this->resource->getTableName(self::TABLE);
        $now = $this->dateTime->gmtDate();

        $conn->beginTransaction();
        try {
            $select = $conn->select()
                ->from($table, ['customer_id', 'expires_at', 'consumed_at'])
                ->where('token_hash = ?', $hash)
                ->forUpdate(true);
            $row = $conn->fetchRow($select);
            if (!$row) {
                $conn->rollBack();
                return null;
            }
            if (!empty($row['consumed_at'])) {
                $conn->rollBack();
                return null;
            }
            if (strtotime((string)$row['expires_at']) < $this->dateTime->gmtTimestamp()) {
                $conn->rollBack();
                return null;
            }

            $updated = $conn->update(
                $table,
                ['consumed_at' => $now],
                ['token_hash = ? AND consumed_at IS NULL' => $hash]
            );
            if (!$updated) {
                $conn->rollBack();
                return null;
            }
            $conn->commit();
            return (int)$row['customer_id'];
        } catch (\Throwable $e) {
            $conn->rollBack();
            throw $e;
        }
    }
}
